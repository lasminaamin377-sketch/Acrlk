package com.acor.audio

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** Unit pemroses. Audio stereo interleaved (L,R,L,R,...) float -1..1. */
interface AcorUnit {
    fun process(buf: FloatArray, frames: Int)
}

class Biquad {
    private var b0 = 1.0
    private var b1 = 0.0
    private var b2 = 0.0
    private var a1 = 0.0
    private var a2 = 0.0
    private val z1 = DoubleArray(2)
    private val z2 = DoubleArray(2)

    fun set(nb0: Double, nb1: Double, nb2: Double, na0: Double, na1: Double, na2: Double) {
        b0 = nb0 / na0
        b1 = nb1 / na0
        b2 = nb2 / na0
        a1 = na1 / na0
        a2 = na2 / na0
    }

    fun tick(x: Float, ch: Int): Float {
        val xd = x.toDouble()
        val y = b0 * xd + z1[ch]
        z1[ch] = b1 * xd - a1 * y + z2[ch]
        z2[ch] = b2 * xd - a2 * y
        return y.toFloat()
    }
}

/** UNIT MIX: penguat/bisu dengan peralihan halus agar tidak berderak. */
class MixUnit : AcorUnit {
    private var current = 1f
    @Volatile private var target = 1f

    fun setGain(g: Float) { target = g }

    override fun process(buf: FloatArray, frames: Int) {
        val start = current
        val end = target
        if (start == 1f && end == 1f) return
        for (f in 0 until frames) {
            val g = start + (end - start) * (f + 1) / frames
            buf[f * 2] *= g
            buf[f * 2 + 1] *= g
        }
        current = end
    }
}

/** UNIT EQ: 3 pita (rendah 120 Hz shelf, tengah 1 kHz, tinggi 6 kHz shelf). */
class EqUnit(private val rate: Int) : AcorUnit {
    private val low = Biquad()
    private val mid = Biquad()
    private val high = Biquad()
    private var lastLow = Float.NaN
    private var lastMid = Float.NaN
    private var lastHigh = Float.NaN

    fun setGains(l: Float, m: Float, h: Float) {
        if (l != lastLow) { lowShelf(low, 120.0, l.toDouble()); lastLow = l }
        if (m != lastMid) { peaking(mid, 1000.0, 0.8, m.toDouble()); lastMid = m }
        if (h != lastHigh) { highShelf(high, 6000.0, h.toDouble()); lastHigh = h }
    }

    override fun process(buf: FloatArray, frames: Int) {
        var i = 0
        for (f in 0 until frames) {
            for (ch in 0..1) {
                var v = buf[i]
                v = low.tick(v, ch)
                v = mid.tick(v, ch)
                v = high.tick(v, ch)
                buf[i] = v
                i++
            }
        }
    }

    private fun lowShelf(bq: Biquad, f0: Double, db: Double) {
        val a = 10.0.pow(db / 40.0)
        val w = 2.0 * PI * f0 / rate
        val cw = cos(w)
        val sw = sin(w)
        val alpha = sw / 2.0 * sqrt(2.0)
        val sa = 2.0 * sqrt(a) * alpha
        bq.set(
            a * ((a + 1) - (a - 1) * cw + sa),
            2 * a * ((a - 1) - (a + 1) * cw),
            a * ((a + 1) - (a - 1) * cw - sa),
            (a + 1) + (a - 1) * cw + sa,
            -2 * ((a - 1) + (a + 1) * cw),
            (a + 1) + (a - 1) * cw - sa
        )
    }

    private fun highShelf(bq: Biquad, f0: Double, db: Double) {
        val a = 10.0.pow(db / 40.0)
        val w = 2.0 * PI * f0 / rate
        val cw = cos(w)
        val sw = sin(w)
        val alpha = sw / 2.0 * sqrt(2.0)
        val sa = 2.0 * sqrt(a) * alpha
        bq.set(
            a * ((a + 1) + (a - 1) * cw + sa),
            -2 * a * ((a - 1) + (a + 1) * cw),
            a * ((a + 1) + (a - 1) * cw - sa),
            (a + 1) - (a - 1) * cw + sa,
            2 * ((a - 1) - (a + 1) * cw),
            (a + 1) - (a - 1) * cw - sa
        )
    }

    private fun peaking(bq: Biquad, f0: Double, q: Double, db: Double) {
        val a = 10.0.pow(db / 40.0)
        val w = 2.0 * PI * f0 / rate
        val cw = cos(w)
        val alpha = sin(w) / (2.0 * q)
        bq.set(
            1.0 + alpha * a,
            -2.0 * cw,
            1.0 - alpha * a,
            1.0 + alpha / a,
            -2.0 * cw,
            1.0 - alpha / a
        )
    }
}

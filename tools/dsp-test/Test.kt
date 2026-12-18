package com.acor.audio
import kotlin.math.*
const val R = 48000
fun sine(freq: Double, amp: Float, n: Int, ch2: Boolean = true): FloatArray {
    val b = FloatArray(n * 2); for (i in 0 until n) { val v = (amp * sin(2 * PI * freq * i / R)).toFloat(); b[2*i] = v; b[2*i+1] = if (ch2) v else 0f }; return b }
fun rms(b: FloatArray, from: Int = 0): Double { var s = 0.0; var c = 0; for (i in from*2 until b.size) { s += b[i]*b[i]; c++ }; return sqrt(s / c) }
fun runUnit(id: String, st: UnitState, input: FloatArray): FloatArray {
    val ch = ChainState.default().withEnabled("mix", false)
    var c = ch.withEnabled(id, true)
    for ((k, v) in st.values) c = c.withValue(id, k, v)
    val out = input.copyOf(); val runner = ChainRunner(R)
    var off = 0; val chunk = 960
    while (off < out.size / 2) { val n = minOf(chunk, out.size / 2 - off); val tmp = out.copyOfRange(off*2, (off+n)*2); runner.process(c, tmp, n); tmp.copyInto(out, off*2); off += n }
    return out
}
var fails = 0
fun check(name: String, ok: Boolean, info: String = "") { println((if (ok) "OK   " else "GAGAL") + " $name $info"); if (!ok) fails++ }
fun main() {
    check("katalog >= 15 unit", UnitCatalog.all.size >= 15, "(${UnitCatalog.all.size})")
    check("id unik", UnitCatalog.all.map { it.id }.toSet().size == UnitCatalog.all.size)
    check("unit baru >= 10", UnitCatalog.all.size - 2 >= 10)
    for (sp in UnitCatalog.all) { val u = sp.create(R); u.update(FloatArray(sp.params.size) { sp.params[it].def }) ; val b = sine(440.0, 0.5f, 960); u.process(b, 960); check("${sp.id} tanpa NaN", b.none { it.isNaN() || it.isInfinite() }) }
    val s1k = sine(1000.0, 0.5f, 48000); val s60 = sine(60.0, 0.5f, 48000); val s10k = sine(10000.0, 0.5f, 48000)
    // hpf 200Hz
    var o = runUnit("hpf", UnitState(true, mapOf("freq" to 200f)), s60)
    check("hpf 200Hz redam 60Hz >10dB", rms(o, 4800) < rms(s60, 4800) * 0.316, "%.3f -> %.3f".format(rms(s60,4800), rms(o,4800)))
    o = runUnit("hpf", UnitState(true, mapOf("freq" to 200f)), s1k)
    check("hpf 200Hz lolos 1kHz", rms(o, 4800) > rms(s1k, 4800) * 0.95)
    o = runUnit("lpf", UnitState(true, mapOf("freq" to 2000f)), s10k)
    check("lpf 2kHz redam 10kHz >15dB", rms(o, 4800) < rms(s10k, 4800) * 0.178, "%.3f".format(rms(o,4800)))
    o = runUnit("lpf", UnitState(true, mapOf("freq" to 2000f)), s1k)
    check("lpf 2kHz lolos 1kHz", rms(o, 4800) > rms(s1k, 4800) * 0.95)
    // limiter
    val loud = sine(1000.0, 1.5f, 48000)
    o = runUnit("limiter", UnitState(true, mapOf("ceil" to -6f)), loud)
    val ceil = 10.0.pow(-6.0/20)
    check("limiter plafon -6dB tidak dilewati", o.maxOf { abs(it) } <= ceil + 1e-4, "maks=%.4f plafon=%.4f".format(o.maxOf{abs(it)}, ceil))
    o = runUnit("limiter", UnitState(true, mapOf("ceil" to -6f)), sine(1000.0, 0.1f, 9600))
    check("limiter tidak menyentuh suara pelan", abs(rms(o) - rms(sine(1000.0, 0.1f, 9600))) < 1e-4)
    // gate
    val quiet = sine(1000.0, 0.001f, 48000)
    o = runUnit("gate", UnitState(true, mapOf("thr" to -40f)), quiet)
    check("gate menutup suara -60dB", rms(o, 9600) < 1e-5, "%.2e".format(rms(o, 9600)))
    o = runUnit("gate", UnitState(true, mapOf("thr" to -40f)), s1k)
    check("gate membuka suara keras", rms(o, 9600) > rms(s1k, 9600) * 0.99)
    // comp
    o = runUnit("comp", UnitState(true, mapOf("thr" to -20f, "ratio" to 10f)), sine(1000.0, 0.9f, 48000))
    check("kompresor menurunkan level >6dB", rms(o, 24000) < rms(sine(1000.0,0.9f,48000), 24000) * 0.5, "%.3f".format(rms(o,24000)))
    // width/mono/swap/balance/phase
    val lOnly = sine(1000.0, 0.5f, 4800, false)
    o = runUnit("mono", UnitState(true), lOnly); check("mono: L=R", (0 until 4800).all { abs(o[2*it]-o[2*it+1]) < 1e-6 } && abs(o[2*100]-lOnly[2*100]/2) < 1e-6)
    o = runUnit("swap", UnitState(true), lOnly); check("swap: kiri pindah ke kanan", (0 until 4800).all { o[2*it] == 0f && o[2*it+1] == lOnly[2*it] })
    o = runUnit("width", UnitState(true, mapOf("w" to 0f)), lOnly); check("width 0% = mono", (0 until 4800).all { abs(o[2*it]-o[2*it+1]) < 1e-6 })
    o = runUnit("width", UnitState(true, mapOf("w" to 100f)), lOnly); check("width 100% = asli", (0 until 4800).all { abs(o[2*it]-lOnly[2*it]) < 1e-6 })
    o = runUnit("balance", UnitState(true, mapOf("b" to 100f)), s1k.copyOf(9600)); check("balance +100: kiri senyap", (0 until 4800).all { o[2*it] == 0f })
    o = runUnit("balance", UnitState(true, mapOf("b" to -50f)), s1k.copyOf(9600)); check("balance -50: kanan setengah", abs(o[2*100+1]-s1k[2*100+1]*0.5f) < 1e-6)
    o = runUnit("phase", UnitState(true, mapOf("l" to 1f)), s1k.copyOf(9600)); check("phase kiri terbalik, kanan tetap", abs(o[2*50]+s1k[2*50]) < 1e-6 && abs(o[2*50+1]-s1k[2*50+1]) < 1e-6)
    // delay: impuls
    val imp = FloatArray(48000 * 2); imp[0] = 1f; imp[1] = 1f
    o = runUnit("delay", UnitState(true, mapOf("ms" to 100f, "fb" to 50f, "mix" to 100f)), imp)
    check("delay: gema pertama di 100ms (4800 frame) = 1.0", abs(o[2*4800] - 1f) < 1e-6, "dapat ${o[2*4800]}")
    check("delay: gema kedua 0.5 di 200ms", abs(o[2*9600] - 0.5f) < 1e-6, "dapat ${o[2*9600]}")
    check("delay: bukan di tempat lain", o[2*4799] == 0f && o[2*4801] == 0f)
    // dc block
    val dc = FloatArray(48000*2) { 0.5f }
    o = runUnit("dcblock", UnitState(true), dc); check("dcblock membuang DC", abs(o[2*47000]) < 0.01, "%.4f".format(o[2*47000]))
    // drive
    o = runUnit("drive", UnitState(true, mapOf("drive" to 24f, "mix" to 100f)), sine(1000.0, 0.8f, 4800))
    check("drive: keluaran dibatasi <= 1", o.maxOf { abs(it) } <= 1.0001f)
    // mix
    o = runUnit("mix", UnitState(true, mapOf("gain" to 0.5f)), s1k.copyOf(9600)); check("mix volume 50%", abs(o[2*4000] - s1k[2*4000]*0.5f) < 1e-5)
    o = runUnit("mix", UnitState(true, mapOf("mute" to 1f)), s1k.copyOf(9600)); check("mix bisu", abs(o[2*4000]) < 1e-6)
    // eq
    o = runUnit("eq3", UnitState(true, mapOf("mid" to 12f)), s1k); check("eq mid +12dB menaikkan 1kHz >3x", rms(o,9600) > rms(s1k,9600)*3.0, "%.2fx".format(rms(o,9600)/rms(s1k,9600)))
    // codec
    var c = ChainState.default().withEnabled("comp", true).withValue("comp", "ratio", 7.5f).moved("limiter", -1)
    val d = ChainState.decode(c.encode())
    check("codec bolak-balik: urutan", d.order == c.order)
    check("codec bolak-balik: nilai", d.state("comp").enabled && abs(d.state("comp").values["ratio"]!! - 7.5f) < 1e-6)
    val d2 = ChainState.decode("order:hpf,zzz,hpf\nzzz|1|a=1\nhpf|1|freq=abc|freq=90\nsampah tanpa pemisah")
    check("decode tahan data rusak", d2.order.first() == "hpf" && d2.order.size == UnitCatalog.all.size && d2.state("hpf").enabled && d2.state("hpf").values["freq"] == 90f)
    check("decode null = bawaan", ChainState.decode(null).state("mix").enabled)
    val lg = ChainState.fromLegacy(true, 0.7f, true, true, 3f, 0f, -3f)
    check("migrasi 0.7.x", lg.state("eq3").enabled && lg.state("eq3").values["low"] == 3f && lg.activeTitles().contains("MIX (bisu)"))
    check("urutan bawaan: limiter terakhir", ChainState.default().order.last() == "limiter")
    println(if (fails == 0) "SEMUA LULUS" else "$fails GAGAL"); if (fails > 0) kotlin.system.exitProcess(1)
}

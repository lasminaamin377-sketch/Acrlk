package com.acor.audio

/** Keadaan satu unit: aktif atau tidak, plus nilai parameter (key -> nilai). */
data class UnitState(val enabled: Boolean = false, val values: Map<String, Float> = emptyMap())

/**
 * Rantai olah: urutan unit + keadaan tiap unit. Tidak bisa diubah (immutable); setiap perubahan
 * membuat objek baru, sehingga pembanding identitas di thread audio murah dan aman.
 */
class ChainState(val order: List<String>, val units: Map<String, UnitState>) {

    fun state(id: String): UnitState = units[id] ?: UnitState()

    fun value(id: String, p: ParamSpec): Float =
        p.clamp(units[id]?.values?.get(p.key) ?: p.def)

    fun withEnabled(id: String, on: Boolean) =
        ChainState(order, units + (id to state(id).copy(enabled = on)))

    fun withValue(id: String, key: String, v: Float): ChainState {
        val s = state(id)
        return ChainState(order, units + (id to s.copy(values = s.values + (key to v))))
    }

    /** Geser unit satu langkah ke atas (-1) atau bawah (+1). */
    fun moved(id: String, delta: Int): ChainState {
        val i = order.indexOf(id)
        val j = i + delta
        if (i < 0 || j < 0 || j >= order.size) return this
        val o = order.toMutableList()
        o[i] = o[j].also { o[j] = o[i] }
        return ChainState(o, units)
    }

    /** Nama unit yang sedang aktif, urut sesuai rantai (untuk peta dan status). */
    fun activeTitles(): List<String> = order.mapNotNull { id ->
        val sp = UnitCatalog.byId(id) ?: return@mapNotNull null
        if (!state(id).enabled) return@mapNotNull null
        if (id == "mix" && value("mix", sp.params[1]) >= 0.5f) "MIX (bisu)" else sp.title
    }

    /** Format teks: baris 1 "order:a,b,c"; baris berikutnya "id|1|kunci=nilai|kunci=nilai". */
    fun encode(): String = buildString {
        append("order:").append(order.joinToString(",")).append('\n')
        for (id in order) {
            val s = state(id)
            append(id).append('|').append(if (s.enabled) 1 else 0)
            for ((k, v) in s.values) append('|').append(k).append('=').append(v)
            append('\n')
        }
    }

    companion object {
        /** Rantai bawaan: semua unit katalog, hanya ACOR MIX yang aktif (volume 100% = tidak mengubah). */
        fun default(): ChainState = ChainState(
            UnitCatalog.all.map { it.id },
            mapOf("mix" to UnitState(true))
        )

        /** Baca teks. Tahan data rusak/lama: unit tak dikenal dibuang, unit baru katalog ditambahkan di akhir. */
        fun decode(text: String?): ChainState {
            if (text.isNullOrBlank()) return default()
            val order = ArrayList<String>()
            val units = HashMap<String, UnitState>()
            for (raw in text.lines()) {
                val line = raw.trim()
                if (line.isEmpty()) continue
                if (line.startsWith("order:")) {
                    line.removePrefix("order:").split(',').map { it.trim() }.filter { it.isNotEmpty() }.forEach {
                        if (UnitCatalog.byId(it) != null && it !in order) order.add(it)
                    }
                    continue
                }
                val parts = line.split('|')
                if (parts.size < 2 || UnitCatalog.byId(parts[0]) == null) continue
                val vals = HashMap<String, Float>()
                for (kv in parts.drop(2)) {
                    val e = kv.indexOf('=')
                    if (e <= 0) continue
                    val f = kv.substring(e + 1).toFloatOrNull() ?: continue
                    vals[kv.substring(0, e)] = f
                }
                units[parts[0]] = UnitState(parts[1] == "1", vals)
            }
            for (sp in UnitCatalog.all) if (sp.id !in order) order.add(sp.id)
            return ChainState(order, units)
        }

        /** Migrasi dari pengaturan ACOR 0.7.x (MIX + EQ tetap). */
        fun fromLegacy(mixOn: Boolean, gain: Float, muted: Boolean, eqOn: Boolean, low: Float, mid: Float, high: Float) =
            default()
                .withEnabled("mix", mixOn).withValue("mix", "gain", gain).withValue("mix", "mute", if (muted) 1f else 0f)
                .withEnabled("eq3", eqOn)
                .withValue("eq3", "low", low).withValue("eq3", "mid", mid).withValue("eq3", "high", high)
    }
}

/** Menjalankan rantai di thread audio. Unit dibuat sekali; parameter dikirim hanya saat berubah. */
class ChainRunner(private val rate: Int) {
    private class Slot(val spec: UnitSpec, val unit: ChainUnit) {
        var applied: UnitState? = null
        var wasOn = false
    }

    private val slots = HashMap<String, Slot>()

    fun process(chain: ChainState, buf: FloatArray, frames: Int) {
        for (id in chain.order) {
            val st = chain.units[id] ?: continue
            if (!st.enabled) { slots[id]?.wasOn = false; continue }
            var slot = slots[id]
            if (slot == null) {
                val sp = UnitCatalog.byId(id) ?: continue
                slot = Slot(sp, sp.create(rate))
                slots[id] = slot
            }
            if (!slot.wasOn) { slot.unit.reset(); slot.applied = null; slot.wasOn = true }
            if (slot.applied !== st) {
                slot.unit.update(FloatArray(slot.spec.params.size) { i -> val p = slot.spec.params[i]; p.clamp(st.values[p.key] ?: p.def) })
                slot.applied = st
            }
            slot.unit.process(buf, frames)
        }
    }
}

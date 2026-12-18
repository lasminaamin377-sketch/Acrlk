package com.acor.audio

import android.media.AudioDeviceInfo
import android.os.Build

enum class NodeRole { SOURCE, WORK, SINK }

/** state: 0 = diam/tersedia, 1 = suara keluar aktif, 2 = perekaman aktif */
data class MapNode(
    val key: String,
    val role: NodeRole,
    val title: String,
    val original: String,
    val detail: String,
    val hasAlias: Boolean,
    val note: String,
    val state: Int,
    val custom: Boolean,
    val customId: String?,
    val legacyKey: String?
)

/** Garis hanya dibuat untuk jalur yang pasti diketahui; [origin] menyebut dari mana kepastiannya. */
data class MapEdge(
    val key: String,
    val fromKey: String,
    val toKey: String,
    val title: String,
    val origin: String,
    val state: Int
)

data class RouteModel(val nodes: List<MapNode>, val edges: List<MapEdge>, val summary: String)

class RecInfo(val deviceId: Int?, val source: Int)
class PipelineSnapshot(val state: PipelineState, val cfg: PipelineConfig, val message: String)

class BuildInput(
    val devices: List<AudioDeviceInfo>,
    val usages: Set<Int>,
    val playing: Boolean,
    val rec: List<RecInfo>,
    val dump: AudioDump?,
    val useDump: Boolean,
    val dumpStatus: String,
    val pipe: PipelineSnapshot?,
    val ownPid: Int
)

object RouteMapBuilder {
    private const val APP_KEY = "map|node|src|app"
    private const val REC_KEY = "map|node|sink|rec"
    const val PIPE_KEY = "map|node|unit|pipeline"

    fun typeName(type: Int): String = when (type) {
        AudioDeviceInfo.TYPE_BUILTIN_MIC -> "Mikrofon internal"
        AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> "Speaker internal"
        AudioDeviceInfo.TYPE_BUILTIN_SPEAKER_SAFE -> "Speaker internal (aman)"
        AudioDeviceInfo.TYPE_BUILTIN_EARPIECE -> "Earpiece"
        AudioDeviceInfo.TYPE_WIRED_HEADSET -> "Headset kabel"
        AudioDeviceInfo.TYPE_WIRED_HEADPHONES -> "Headphone kabel"
        AudioDeviceInfo.TYPE_LINE_ANALOG -> "Line analog"
        AudioDeviceInfo.TYPE_LINE_DIGITAL -> "Line digital"
        AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_ACCESSORY -> "USB audio"
        AudioDeviceInfo.TYPE_HDMI, AudioDeviceInfo.TYPE_HDMI_ARC -> "HDMI"
        AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> "Bluetooth A2DP"
        AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> "Bluetooth SCO"
        AudioDeviceInfo.TYPE_REMOTE_SUBMIX -> "Remote submix (virtual)"
        AudioDeviceInfo.TYPE_TELEPHONY -> "Telepon"
        AudioDeviceInfo.TYPE_FM_TUNER -> "Tuner FM"
        else -> "Tipe $type"
    }

    fun usageNames(usages: Set<Int>): String {
        val names = LinkedHashSet<String>()
        for (u in usages.sorted()) names.add(usageLabel(u.toString()))
        return names.joinToString(" • ")
    }

    /** Usage bisa berupa angka (API) atau nama (USAGE_MEDIA, dari dump). */
    fun usageLabel(u: String): String {
        val n = u.removePrefix("USAGE_").uppercase()
        return when (n) {
            "1", "MEDIA" -> "Media"
            "2", "VOICE_COMMUNICATION" -> "Panggilan suara"
            "3", "VOICE_COMMUNICATION_SIGNALLING" -> "Sinyal panggilan"
            "4", "ALARM" -> "Alarm"
            "5", "7", "8", "9", "10", "NOTIFICATION", "NOTIFICATION_EVENT", "NOTIFICATION_COMMUNICATION_REQUEST",
            "NOTIFICATION_COMMUNICATION_INSTANT", "NOTIFICATION_COMMUNICATION_DELAYED", "NOTIFICATION_TELEPHONY_RINGTONE" -> "Notifikasi"
            "6", "NOTIFICATION_RINGTONE" -> "Nada dering"
            "11", "ASSISTANCE_ACCESSIBILITY" -> "Aksesibilitas"
            "12", "ASSISTANCE_NAVIGATION_GUIDANCE" -> "Navigasi"
            "13", "ASSISTANCE_SONIFICATION" -> "Suara sistem"
            "14", "GAME" -> "Game"
            "16", "ASSISTANT" -> "Asisten"
            "?" -> "tipe tidak terbaca"
            else -> "Lainnya"
        }
    }

    private fun mk(
        store: RouteMapStore, key: String, role: NodeRole, original: String, detail: String,
        state: Int, customId: String? = null, legacyKey: String? = null
    ): MapNode {
        val alias = store.alias(key) ?: (if (legacyKey != null) store.alias(legacyKey) else null)
        return MapNode(
            key, role, alias ?: original, original, detail, alias != null,
            store.note(key), state, customId != null, customId, legacyKey
        )
    }

    private fun deviceName(d: AudioDeviceInfo): String =
        d.productName?.toString()?.ifBlank { "Perangkat tanpa nama" } ?: "Perangkat tanpa nama"

    /** Format kunci sama dengan label pada daftar perangkat (tipe|alamat|nama). */
    private fun legacyKey(d: AudioDeviceInfo, original: String): String {
        val address = if (Build.VERSION.SDK_INT >= 28) d.address.orEmpty() else ""
        return "${d.type}|$address|$original"
    }

    fun build(inp: BuildInput, store: RouteMapStore): RouteModel {
        val inputs = inp.devices.filter { it.isSource }
        val outputs = inp.devices.filter { it.isSink }
        val dump = if (inp.useDump) inp.dump else null

        val nodes = ArrayList<MapNode>()
        val edges = ArrayList<MapEdge>()
        val byKey = HashMap<String, MapNode>()
        val stateOf = HashMap<String, Int>()
        val edgeKeys = HashSet<String>()

        fun addNode(n: MapNode) { if (byKey.putIfAbsent(n.key, n) == null) nodes.add(n) }
        fun addEdge(from: String, to: String, state: Int, origin: String) {
            val a = byKey[from] ?: return
            val b = byKey[to] ?: return
            val key = "map|edge|$from>$to"
            if (!edgeKeys.add(key)) return
            edges.add(MapEdge(key, from, to, "${a.title} → ${b.title}", origin, state))
        }

        // --- perangkat dari Android: pasti ada
        val inKeys = HashMap<Int, String>()   // id perangkat -> key
        val outKeys = HashMap<Int, String>()
        val recDevIds = inp.rec.mapNotNull { it.deviceId }.toSet()
        val recSubmix = inp.rec.any { it.source == 8 }

        // dulu tentukan status aktif dari dump
        val activeOutTypes = HashSet<Int>()
        if (dump != null) {
            for (t in dump.threads) if (t.isOutput && t.tracks.any { it.active }) {
                for (dn in t.devices) activeOutTypes.addAll(AudioDumpParser.typesFor(dn, true))
            }
        }

        for (d in inputs) {
            val original = deviceName(d)
            val legacy = legacyKey(d, original)
            val key = "map|node|in|$legacy"
            if (byKey.containsKey(key)) continue
            val active = recDevIds.contains(d.id) || (recSubmix && d.type == AudioDeviceInfo.TYPE_REMOTE_SUBMIX)
            addNode(mk(store, key, NodeRole.SOURCE, original, typeName(d.type) + (if (active) " • merekam" else ""), if (active) 2 else 0, null, legacy))
            inKeys[d.id] = key
        }
        for (d in outputs) {
            val original = deviceName(d)
            val legacy = legacyKey(d, original)
            val key = "map|node|out|$legacy"
            if (byKey.containsKey(key)) continue
            val active = activeOutTypes.contains(d.type)
            addNode(mk(store, key, NodeRole.SINK, original, typeName(d.type) + (if (active) " • ada suara (dump)" else ""), if (active) 1 else 0, null, legacy))
            outKeys[d.id] = key
        }

        fun outKeyFor(name: String): String {
            val types = AudioDumpParser.typesFor(name, true)
            val dev = outputs.firstOrNull { it.type in types }
            if (dev != null) outKeys[dev.id]?.let { return it }
            val key = "map|node|dump|out|$name"
            addNode(mk(store, key, NodeRole.SINK, name, "perangkat dari dump (tidak ada di daftar Android)", 1))
            return key
        }
        fun inKeyFor(name: String): String {
            val types = AudioDumpParser.typesFor(name, false)
            val dev = inputs.firstOrNull { it.type in types }
            if (dev != null) inKeys[dev.id]?.let { return it }
            val key = "map|node|dump|in|$name"
            addNode(mk(store, key, NodeRole.SOURCE, name, "perangkat dari dump (tidak ada di daftar Android)", 2))
            return key
        }

        // --- unit yang bekerja (Pipeline)
        val pipe = inp.pipe
        if (pipe != null && pipe.state != PipelineState.IDLE) {
            val c = pipe.cfg
            val parts = ArrayList<String>()
            parts.add(if (pipe.state == PipelineState.RUNNING) "jalan" else pipe.state.name.lowercase())
            parts.addAll(c.chain.activeTitles())
            val want = when {
                c.sinkKind == SinkKind.ALSA -> "tujuan: ${c.sinkText()}"
                c.outputLabel.isNotBlank() -> "tujuan diminta: ${c.outputLabel}"
                else -> "tujuan: bawaan Android"
            }
            addNode(
                mk(
                    store, PIPE_KEY, NodeRole.WORK, "ACOR PIPELINE",
                    parts.joinToString(" • ") + " • " + want,
                    if (pipe.state == PipelineState.RUNNING) 1 else 0
                )
            )
        }

        // --- pemutaran
        var playbackKnown = false
        if (dump != null) {
            val usageByPid = HashMap<Int, String>()
            for (p in dump.playbacks) if (p.state.equals("started", true) || !usageByPid.containsKey(p.pid)) usageByPid[p.pid] = p.usage
            for (t in dump.threads) {
                if (!t.isOutput) continue
                val actives = t.tracks.filter { it.active }
                if (actives.isEmpty() || t.devices.isEmpty()) continue
                for (tr in actives) {
                    playbackKnown = true
                    val fromKey: String
                    if (tr.pid == inp.ownPid && byKey.containsKey(PIPE_KEY)) {
                        fromKey = PIPE_KEY
                    } else {
                        val name = dump.appName(tr.pid)
                        fromKey = "map|node|app|$name"
                        val usage = usageByPid[tr.pid]?.let { usageLabel(it) } ?: "memutar"
                        addNode(mk(store, fromKey, NodeRole.SOURCE, name, "memutar • $usage", 1))
                    }
                    for (dn in t.devices) {
                        val to = outKeyFor(dn)
                        addEdge(fromKey, to, 1, "dump audio_flinger (thread ${t.type.ifBlank { t.kind }}, ${t.rate} Hz)")
                    }
                }
            }
        }
        if (!playbackKnown) {
            val detail = if (inp.playing) {
                val n = usageNames(inp.usages)
                (if (n.isEmpty()) "suara aplikasi aktif" else n) + " • tujuan: tidak diketahui"
            } else "tidak ada suara aplikasi"
            addNode(mk(store, APP_KEY, NodeRole.SOURCE, "APLIKASI / MEDIA", detail, if (inp.playing) 1 else 0))
        }

        // sumber yang diambil Pipeline (dari konfigurasi ACOR sendiri)
        if (pipe != null && byKey.containsKey(PIPE_KEY) && pipe.cfg.sourcePackage.isNotBlank()) {
            val src = byKey.values.firstOrNull { it.role == NodeRole.SOURCE && it.original == pipe.cfg.sourcePackage }
            if (src != null) addEdge(src.key, PIPE_KEY, 1, "konfigurasi Pipeline ACOR")
        }

        // --- perekaman
        var recKnown = false
        if (dump != null) {
            for (t in dump.threads) {
                if (t.isOutput) continue
                for (tr in t.tracks.filter { it.active }) {
                    recKnown = true
                    val name = dump.appName(tr.pid)
                    val rk = "map|node|rec|$name"
                    addNode(mk(store, rk, NodeRole.SINK, name, "merekam", 2))
                    for (dn in t.devices) addEdge(inKeyFor(dn), rk, 2, "dump audio_flinger (thread ${t.type.ifBlank { t.kind }})")
                }
            }
        }
        if (!recKnown) {
            val n = inp.rec.size
            addNode(mk(store, REC_KEY, NodeRole.SINK, "APLIKASI PEREKAM", if (n > 0) "$n perekaman aktif" else "tidak ada perekaman", if (n > 0) 2 else 0))
            for (r in inp.rec) {
                val id = r.deviceId
                val from = when {
                    id != null && inKeys.containsKey(id) -> inKeys[id]
                    r.source == 8 -> inputs.firstOrNull { it.type == AudioDeviceInfo.TYPE_REMOTE_SUBMIX }?.let { inKeys[it.id] }
                    else -> null
                }
                if (from != null) addEdge(from, REC_KEY, 2, "laporan Android (perekaman aktif)")
            }
        }

        // --- titik buatan sendiri (tidak dipantau, tanpa garis)
        for (c in store.customNodes()) {
            val key = "map|node|custom|${c.id}"
            addNode(mk(store, key, if (c.sink) NodeRole.SINK else NodeRole.SOURCE, c.name, "titik buatan • tidak dipantau", 0, c.id))
        }

        // --- ringkasan
        val sb = StringBuilder()
        if (inp.playing) {
            val names = usageNames(inp.usages)
            sb.append("● Suara keluar AKTIF")
            if (names.isNotEmpty()) sb.append(": ").append(names)
            if (!playbackKnown) sb.append("\nTujuan suara: tidak diketahui")
        } else sb.append("○ Tidak ada suara keluar dari aplikasi")
        sb.append('\n')
        sb.append(if (inp.rec.isNotEmpty()) "● Perekaman aktif: ${inp.rec.size}" else "○ Tidak ada perekaman")
        sb.append("\nSumber data: ").append(
            when {
                !inp.useDump -> "Android saja"
                dump != null -> "Android + dump sistem (${dump.via}, ${dump.threads.size} thread, ${dump.trackCount} track)"
                else -> "Android saja (${inp.dumpStatus})"
            }
        )
        if (dump != null && dump.threads.isNotEmpty() && dump.trackCount == 0) {
            sb.append("\nCatatan: dump terbaca tetapi daftar track tidak dikenali. Tekan SALIN DUMP MENTAH dan kirim ke Claude.")
        }
        return RouteModel(nodes, edges, sb.toString())
    }
}

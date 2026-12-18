package com.acor.audio

/** Port 8899: padanan androlink_ui.py (matriks 8x8 + engine). Logika dari AndroLink v2. */
class PatchbayServer(port: Int, private val html: String) : MiniServer(port) {
    private val m = Array(8) { r -> FloatArray(8) { c -> if (r == c) 1f else 0f } }

    // Tulis ke file sementara lalu mv, supaya engine tidak pernah membaca file setengah jadi.
    private fun save() {
        val sb = StringBuilder("(")
        for (i in 0 until 8) {
            for (o in 0 until 8) {
                val g = m[i][o]
                if (g > 0f) sb.append("echo '$i $o $g';")
            }
        }
        sb.append(":) > ${LinkPaths.CFG}.tmp && mv -f ${LinkPaths.CFG}.tmp ${LinkPaths.CFG}")
        LinkRootShell.exec(sb.toString())
    }

    fun init() {
        synchronized(this) { save() }
    }

    override fun handle(path: String, q: Map<String, String>): Resp {
        return when (path) {
            "/" -> Resp.html(html)
            "/state" -> synchronized(this) {
                Resp.json(m.joinToString(",", "[", "]") { row -> row.joinToString(",", "[", "]") })
            }
            "/toggle" -> {
                val r = q["r"]?.toIntOrNull()
                val c = q["c"]?.toIntOrNull()
                val v = q["v"]?.toFloatOrNull()
                if (r == null || c == null || v == null || r !in 0..7 || c !in 0..7 || v.isNaN()) {
                    Resp.bad()
                } else {
                    synchronized(this) {
                        m[r][c] = v.coerceIn(0f, 4f)
                        save()
                    }
                    Resp.ok()
                }
            }
            "/ctrl" -> when (q["a"]) {
                "start" -> {
                    synchronized(this) { save() }
                    LinkRootShell.exec(
                        "killall androlink_engine 2>/dev/null; : > ${LinkPaths.LOG_PATCHBAY}; " +
                            "${LinkPaths.BIN}/androlink_engine ${LinkPaths.CFG} > ${LinkPaths.LOG_PATCHBAY} 2>&1 < /dev/null &"
                    )
                    Resp.ok()
                }
                "stop" -> {
                    LinkRootShell.exec(
                        "killall androlink_engine 2>/dev/null; echo '[ENGINE DIMATIKAN]' >> ${LinkPaths.LOG_PATCHBAY}"
                    )
                    Resp.ok()
                }
                "clear" -> {
                    synchronized(this) {
                        for (row in m) row.fill(0f)
                        save()
                    }
                    Resp.ok()
                }
                else -> Resp.bad()
            }
            "/log" -> {
                val t = LinkRootShell.exec("[ -f ${LinkPaths.LOG_PATCHBAY} ] && cat ${LinkPaths.LOG_PATCHBAY} || echo __NOFILE__")
                Resp.text(if (t.trim() == "__NOFILE__") "Menunggu START ENGINE..." else t)
            }
            else -> Resp.notFound()
        }
    }
}

/** Port 8898: padanan app.py (router 2 kanal + monitor mixer). */
class RouterServer(port: Int, private val html: String) : MiniServer(port) {
    private fun num(s: String?): Int? {
        val v = s?.toIntOrNull()
        return if (v != null && v in 0..99) v else null
    }

    override fun handle(path: String, q: Map<String, String>): Resp {
        return when (path) {
            "/" -> Resp.html(html)
            "/run" -> {
                val kill = "killall router monitor_mixer 2>/dev/null; : > ${LinkPaths.LOG_ROUTER}; "
                if (q["cmd"] == "route") {
                    val ic = num(q["ic"])
                    val idv = num(q["id"])
                    val oc = num(q["oc"])
                    val od = num(q["od"])
                    if (ic == null || idv == null || oc == null || od == null) {
                        Resp.bad()
                    } else {
                        LinkRootShell.exec(
                            kill + "${LinkPaths.BIN}/router $ic $idv $oc $od > ${LinkPaths.LOG_ROUTER} 2>&1 < /dev/null &"
                        )
                        Resp.ok()
                    }
                } else {
                    LinkRootShell.exec(
                        kill + "${LinkPaths.BIN}/monitor_mixer 0 > ${LinkPaths.LOG_ROUTER} 2>&1 < /dev/null &"
                    )
                    Resp.ok()
                }
            }
            "/stop" -> {
                LinkRootShell.exec(
                    "killall router monitor_mixer 2>/dev/null; printf '\\n[DIHENTIKAN]\\n' >> ${LinkPaths.LOG_ROUTER}"
                )
                Resp.ok()
            }
            "/log" -> {
                val t = LinkRootShell.exec("[ -f ${LinkPaths.LOG_ROUTER} ] && cat ${LinkPaths.LOG_ROUTER} || echo __NOFILE__")
                Resp.text(if (t.trim() == "__NOFILE__") "Menunggu perintah..." else t)
            }
            else -> Resp.notFound()
        }
    }
}

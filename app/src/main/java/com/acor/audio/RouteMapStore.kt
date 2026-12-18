package com.acor.audio

import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

data class CustomNode(val id: String, val name: String, val sink: Boolean)

/**
 * Alias disimpan di SharedPreferences "labels" (sama dengan label daftar perangkat),
 * catatan spesifikasi dan titik buatan sendiri di SharedPreferences "extra".
 */
class RouteMapStore(
    private val labels: SharedPreferences,
    private val extra: SharedPreferences
) {
    fun alias(key: String): String? {
        val v = labels.getString(key, null)
        return if (v.isNullOrBlank()) null else v
    }

    fun setAlias(key: String, value: String) {
        val v = value.trim()
        val e = labels.edit()
        if (v.isEmpty()) e.remove(key) else e.putString(key, v)
        e.apply()
    }

    fun note(key: String): String = extra.getString("note|$key", "") ?: ""

    fun setNote(key: String, value: String) {
        val v = value.trim()
        val e = extra.edit()
        if (v.isEmpty()) e.remove("note|$key") else e.putString("note|$key", v)
        e.apply()
    }

    fun customNodes(): List<CustomNode> {
        val raw = extra.getString("custom_nodes", null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            val out = ArrayList<CustomNode>()
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                out.add(CustomNode(o.getString("id"), o.getString("name"), o.getBoolean("sink")))
            }
            out
        } catch (e: Exception) {
            AcorLog.e("RouteMapStore", "baca titik buatan gagal", e)
            emptyList()
        }
    }

    private fun saveCustom(list: List<CustomNode>) {
        val arr = JSONArray()
        for (n in list) {
            val o = JSONObject()
            o.put("id", n.id)
            o.put("name", n.name)
            o.put("sink", n.sink)
            arr.put(o)
        }
        extra.edit().putString("custom_nodes", arr.toString()).apply()
    }

    fun useDump(): Boolean = extra.getBoolean("use_dump", false)

    fun setUseDump(v: Boolean) { extra.edit().putBoolean("use_dump", v).apply() }

    fun addCustom(node: CustomNode) {
        saveCustom(customNodes() + node)
    }

    fun removeCustom(id: String) {
        saveCustom(customNodes().filter { it.id != id })
    }
}

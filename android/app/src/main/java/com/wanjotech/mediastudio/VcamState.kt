package com.wanjotech.mediastudio

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** One loaded photo or video. [edit] is the resize/rotate adjustment (JSON) applied to the file itself. */
data class VItem(val id: String, val uri: String, val type: String, val edit: String? = null)

/**
 * Everything the app knows: loaded media, which one is showing, and the camera options.
 * Always change it from the main thread. [json] is a ready-made copy that the in-app browser's
 * virtual camera reads from any thread.
 */
class VcamState(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("vcam", Context.MODE_PRIVATE)

    var items by mutableStateOf(listOf<VItem>()); private set
    var index by mutableIntStateOf(0); private set
    var enabled by mutableStateOf(false); private set
    var mirror by mutableStateOf(false); private set
    var fitCover by mutableStateOf(true); private set
    var loop by mutableStateOf(true); private set
    var previewReady by mutableStateOf(false)

    @Volatile
    var json: String = "{}"
        private set

    init {
        runCatching {
            val arr = JSONArray(prefs.getString("items", "[]"))
            items = (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                VItem(o.getString("id"), o.getString("uri"), o.getString("type"), o.optString("edit", "").ifEmpty { null })
            }
        }
        index = prefs.getInt("index", 0).coerceIn(0, maxOf(0, items.size - 1))
        mirror = prefs.getBoolean("mirror", false)
        fitCover = prefs.getBoolean("fitCover", true)
        loop = prefs.getBoolean("loop", true)
        publish()
    }

    val current: VItem? get() = items.getOrNull(index)

    fun add(newItems: List<Pair<String, String>>) {
        if (newItems.isEmpty()) return
        val have = items.map { it.uri }.toSet()
        val fresh = newItems.filter { it.first !in have }
            .map { VItem(UUID.randomUUID().toString().replace("-", ""), it.first, it.second) }
        if (fresh.isEmpty()) return
        items = items + fresh
        index = items.size - fresh.size   // show the first newly added file
        changed()
    }

    fun remove(id: String) {
        val i = items.indexOfFirst { it.id == id }
        if (i < 0) return
        items = items.filter { it.id != id }
        if (i < index) index--
        index = index.coerceIn(0, maxOf(0, items.size - 1))
        changed()
    }

    fun select(i: Int) {
        if (items.isEmpty()) return
        index = ((i % items.size) + items.size) % items.size
        changed()
    }

    fun step(delta: Int) = select(index + delta)

    fun setEdit(id: String, edit: String?) {
        items = items.map { if (it.id == id) it.copy(edit = edit?.takeIf { e -> e.isNotBlank() && e != "null" }) else it }
        changed()
    }

    fun turnCamera(v: Boolean) { enabled = v; publish() }
    fun changeMirror(v: Boolean) { mirror = v; changed() }
    fun changeFit(v: Boolean) { fitCover = v; changed() }
    fun changeLoop(v: Boolean) { loop = v; changed() }

    private fun changed() { save(); publish() }

    private fun save() {
        val arr = JSONArray()
        items.forEach {
            val o = JSONObject().put("id", it.id).put("uri", it.uri).put("type", it.type)
            if (it.edit != null) o.put("edit", it.edit)
            arr.put(o)
        }
        prefs.edit()
            .putString("items", arr.toString()).putInt("index", index)
            .putBoolean("mirror", mirror).putBoolean("fitCover", fitCover).putBoolean("loop", loop)
            .apply()
    }

    /** What the page-side camera (assets/web/vcam.js) reads. */
    private fun publish() {
        val o = JSONObject()
        o.put("enabled", enabled)
        o.put("mirror", mirror)
        o.put("fit", if (fitCover) "cover" else "contain")
        o.put("loop", loop)
        current?.let { cur ->
            o.put("item", itemJson(cur, withEdit = false))
            cur.edit?.let { e -> runCatching { o.put("edit", JSONObject(e)) } }
        }
        json = o.toString()
    }

    fun itemJson(item: VItem, withEdit: Boolean = true): JSONObject {
        val o = JSONObject().put("id", item.id).put("type", item.type).put("url", "https://vcam.local/m/${item.id}")
        val edit = item.edit
        if (withEdit && edit != null) runCatching { o.put("edit", JSONObject(edit)) }
        return o
    }
}

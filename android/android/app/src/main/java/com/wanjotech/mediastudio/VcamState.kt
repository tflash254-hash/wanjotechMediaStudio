package com.wanjotech.mediastudio

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import kotlin.math.abs

/** One loaded photo or video. The resize/rotate adjustment of each file is kept separately (see [VcamState.editOf]). */
data class VItem(val id: String, val uri: String, val type: String)

/**
 * Everything the app knows: loaded media, which one is showing, and the camera options.
 * Always change it from the main thread. [json] and [rev] are copies that the in-app browser's
 * virtual camera reads from any thread. Adjustments are kept outside Compose state on purpose, so
 * dragging or pinching a picture never makes the screens redraw.
 */
class VcamState(context: Context) {
    private val appContext = context.applicationContext

    /** The file as base64 for the page (sites with a strict content policy cannot load it by address). "" if too big. */
    fun mediaBase64(id: String): String {
        if (!enabled) return ""
        val item = items.firstOrNull { it.id == id } ?: return ""
        val cap = if (item.type == "video") 24L * 1024 * 1024 else 40L * 1024 * 1024
        return try {
            val uri = android.net.Uri.parse(item.uri)
            appContext.contentResolver.openInputStream(uri)?.use { ins ->
                val out = java.io.ByteArrayOutputStream()
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val n = ins.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    if (out.size() > cap) return ""
                }
                android.util.Base64.encodeToString(out.toByteArray(), android.util.Base64.NO_WRAP)
            } ?: ""
        } catch (e: Exception) { "" }
    }

    private val prefs = context.applicationContext.getSharedPreferences("vcam", Context.MODE_PRIVATE)
    private val handler = Handler(Looper.getMainLooper())
    private val edits = HashMap<String, String>()
    private val saveTask = Runnable { save() }

    var items by mutableStateOf(listOf<VItem>()); private set
    var index by mutableIntStateOf(0); private set
    var enabled by mutableStateOf(false); private set
    var mirror by mutableStateOf(false); private set
    var fitCover by mutableStateOf(true); private set
    var loop by mutableStateOf(true); private set
    var matchSite by mutableStateOf(true); private set
    var siteRatio by mutableFloatStateOf(0f); private set
    var showBox by mutableStateOf(true); private set
    var touchAdjust by mutableStateOf(false); private set
    var pin by mutableStateOf(false); private set
    var plainMode by mutableStateOf(false); private set
    var chromeIdentity by mutableStateOf(true); private set
    var boxLevel by mutableIntStateOf(1); private set
    var selectedDeviceId by mutableStateOf<String?>(null); private set

    @Volatile
    var json: String = "{}"
        private set

    @Volatile
    var rev: Int = 0
        private set

    private var nonce = 0

    init {
        runCatching {
            val arr = JSONArray(prefs.getString("items", "[]"))
            val list = ArrayList<VItem>()
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val item = VItem(o.getString("id"), o.getString("uri"), o.getString("type"))
                list.add(item)
                val e = o.optString("edit", "")
                if (e.isNotEmpty()) edits[item.id] = e
            }
            items = list
        }
        index = prefs.getInt("index", 0).coerceIn(0, maxOf(0, items.size - 1))
        mirror = prefs.getBoolean("mirror", false)
        fitCover = prefs.getBoolean("fitCover", true)
        loop = prefs.getBoolean("loop", true)
        matchSite = prefs.getBoolean("matchSite", true)
        boxLevel = prefs.getInt("boxLevel", 1).coerceIn(0, 2)
        showBox = prefs.getBoolean("showBox", true)
        pin = prefs.getBoolean("pin", false)
        plainMode = prefs.getBoolean("plainMode", false)
        selectedDeviceId = prefs.getString("selectedDeviceId", null)
        chromeIdentity = prefs.getBoolean("chromeIdentity", true)
        publish()
    }

    val current: VItem? get() = items.getOrNull(index)

    fun editOf(id: String): String? = edits[id]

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
        edits.remove(id)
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

    /** Called while the picture is being moved / resized: cheap, no screen redraw. */
    fun setEdit(id: String, edit: String?) {
        if (edit.isNullOrBlank() || edit == "null") edits.remove(id) else edits[id] = edit
        publish()
        scheduleSave()
    }

    fun turnCamera(v: Boolean) { enabled = v; publish() }
    fun changeMirror(v: Boolean) { mirror = v; changed() }
    fun changeFit(v: Boolean) { fitCover = v; changed() }
    fun changeLoop(v: Boolean) { loop = v; changed() }
    fun changeMatchSite(v: Boolean) { matchSite = v; changed() }
    fun changeShowBox(v: Boolean) { showBox = v; changed() }
    fun changeTouch(v: Boolean) { touchAdjust = v; publish() }
    fun changePin(v: Boolean) { pin = v; changed() }
    fun changePlain(v: Boolean) { plainMode = v; changed() }
    fun changeIdentity(v: Boolean) { chromeIdentity = v; changed() }
    fun changeBoxLevel(v: Int) { boxLevel = v.coerceIn(0, 2); changed() }
    fun changeSelectedDevice(id: String?) { selectedDeviceId = id; prefs.edit().putString("selectedDeviceId", id).apply(); publish() }

    /** The website's camera box was measured by the page. */
    fun reportSite(w: Double, h: Double) {
        if (w < 20 || h < 20) return
        val r = (w / h).toFloat()
        if (abs(r - siteRatio) > 0.01f) { siteRatio = r; publish() }
    }

    /** Make the website reload the current file (fixes a feed that stopped showing). */
    fun refreshFeed() { nonce++; publish() }

    private fun changed() { scheduleSave(); publish() }

    private fun scheduleSave() {
        handler.removeCallbacks(saveTask)
        handler.postDelayed(saveTask, 400)
    }

    fun flush() {
        handler.removeCallbacks(saveTask)
        save()
    }

    private fun save() {
        val arr = JSONArray()
        items.forEach {
            val o = JSONObject().put("id", it.id).put("uri", it.uri).put("type", it.type)
            edits[it.id]?.let { e -> o.put("edit", e) }
            arr.put(o)
        }
        prefs.edit()
            .putString("items", arr.toString()).putInt("index", index)
            .putBoolean("mirror", mirror).putBoolean("fitCover", fitCover).putBoolean("loop", loop)
            .putBoolean("matchSite", matchSite).putInt("boxLevel", boxLevel).putBoolean("showBox", showBox).putBoolean("pin", pin).putBoolean("plainMode", plainMode).putBoolean("chromeIdentity", chromeIdentity)
            .apply()
    }

    /** What the page-side camera (assets/web/vcam.js) reads. */
    private fun publish() {
        val o = JSONObject()
        o.put("enabled", enabled)
        o.put("mirror", mirror)
        o.put("fit", if (fitCover) "cover" else "contain")
        o.put("loop", loop)
        o.put("nonce", nonce)
        o.put("box", JSONObject().put("show", showBox).put("level", boxLevel))
        o.put("touch", touchAdjust)
        o.put("pin", pin)
        o.put("match", matchSite)
        o.put("site", siteRatio.toDouble())
        current?.let { cur ->
            o.put("item", itemJson(cur, withEdit = false))
            edits[cur.id]?.let { e -> runCatching { o.put("edit", JSONObject(e)) } }
        }
        json = o.toString()
        rev++
    }

    fun itemJson(item: VItem, withEdit: Boolean = true): JSONObject {
        val o = JSONObject().put("id", item.id).put("type", item.type).put("url", "https://vcam.local/m/${item.id}")
        val edit = edits[item.id]
        if (withEdit && edit != null) runCatching { o.put("edit", JSONObject(edit)) }
        return o
    }
}

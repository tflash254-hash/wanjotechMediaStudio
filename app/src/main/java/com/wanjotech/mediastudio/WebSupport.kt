package com.wanjotech.mediastudio

import android.content.Context
import android.net.Uri
import android.util.Base64
import android.webkit.JavascriptInterface
import com.wanjotech.mediastudio.camera.CameraProfileStore
import com.wanjotech.mediastudio.camera.ExifForger
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import java.io.ByteArrayInputStream
import java.io.FilterInputStream
import java.io.InputStream

/** Exposed to every site opened in the browser: it can read the camera state and report the size of its camera box. */
class SiteBridge(private val context: Context, private val state: VcamState, private val post: (() -> Unit) -> Unit) {
    @JavascriptInterface
    fun state(): String = state.json

    /** The loaded file's bytes (base64), so the page can draw it even when its security policy blocks outside images. */
    @JavascriptInterface
    fun media(id: String): String = state.mediaBase64(id)

    @JavascriptInterface
    fun rev(): Int = state.rev

    @JavascriptInterface
    fun siteBox(w: Double, h: Double) { post { state.reportSite(w, h) } }

    /** Adjustments made on the floating preview or by touch on the page (only for the file that is showing). */
    @JavascriptInterface
    fun onEdit(id: String, json: String) { post { if (state.current?.id == id) state.setEdit(id, json) } }

    @JavascriptInterface
    fun setMirror(on: Boolean) { post { state.changeMirror(on) } }

    @JavascriptInterface
    fun refreshFeed() { post { state.refreshFeed() } }

    /** True when the person switched the camera script off to browse normally. */
    @JavascriptInterface
    fun plain(): Boolean = state.plainMode

    @JavascriptInterface
    fun hideBox() { post { state.changeShowBox(false) } }

    @JavascriptInterface
    fun setBoxLevel(level: Int) { post { state.changeBoxLevel(level) } }

    @JavascriptInterface
    fun forgeExif(base64Jpeg: String): String = try {
        val raw = Base64.decode(base64Jpeg, Base64.DEFAULT)
        val out = ExifForger.forge(raw, CameraProfileStore.get(context), null)
        Base64.encodeToString(out, Base64.NO_WRAP)
    } catch (_: Exception) {
        base64Jpeg
    }

    @JavascriptInterface
    fun profileJson(): String = try {
        CameraProfileStore.get(context).toJson().toString()
    } catch (_: Exception) {
        "{}"
    }
}

/** Exposed to the app's own preview pages only. */
class PreviewBridge(
    private val state: VcamState,
    private val post: (() -> Unit) -> Unit,
    private val ready: () -> Unit
) {
    @JavascriptInterface
    fun onEdit(id: String, json: String) { post { state.setEdit(id, json) } }

    @JavascriptInterface
    fun previewReady() { post { ready() } }
}

private fun cors(extra: Map<String, String> = emptyMap()): MutableMap<String, String> {
    val h = mutableMapOf("Access-Control-Allow-Origin" to "*", "Cache-Control" to "no-store")
    h.putAll(extra)
    return h
}

private fun notFound() = WebResourceResponse("text/plain", "utf-8", 404, "Not Found", cors(), ByteArrayInputStream(ByteArray(0)))

private class Limited(input: InputStream, private var left: Long) : FilterInputStream(input) {
    override fun read(): Int {
        if (left <= 0) return -1
        val r = super.read()
        if (r >= 0) left--
        return r
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (left <= 0) return -1
        val r = super.read(b, off, minOf(len.toLong(), left).toInt())
        if (r > 0) left -= r
        return r
    }
}

private fun skipFully(s: InputStream, n: Long) {
    var left = n
    while (left > 0) {
        val k = s.skip(left)
        if (k <= 0) { if (s.read() < 0) break else left-- } else left -= k
    }
}

/**
 * Answers requests to the private address https://vcam.local/ (nothing goes to the network):
 *   /m/<id>        the loaded photo or video (with range support so videos loop and seek)
 *   /app/<file>    the app's own pages from assets/web (preview page only)
 */
fun serveVcam(context: Context, state: VcamState, request: WebResourceRequest, allowApp: Boolean): WebResourceResponse {
    val path = request.url.path.orEmpty()
    if (path.startsWith("/app/")) {
        if (!allowApp) return notFound()
        val name = path.removePrefix("/app/")
        if (name.contains("..") || name.contains('/')) return notFound()
        val mime = when (name.substringAfterLast('.', "")) {
            "html" -> "text/html"
            "js" -> "application/javascript"
            "css" -> "text/css"
            else -> "application/octet-stream"
        }
        return try {
            WebResourceResponse(mime, "utf-8", 200, "OK", cors(), context.assets.open("web/$name"))
        } catch (e: Exception) { notFound() }
    }
    if (!path.startsWith("/m/")) return notFound()
    // Pages in the browser only get the media while the virtual camera is switched on.
    if (!allowApp && !state.enabled) return notFound()
    val id = path.removePrefix("/m/")
    val item = state.items.firstOrNull { it.id == id } ?: return notFound()
    val uri = Uri.parse(item.uri)
    val resolver = context.contentResolver
    val mime = resolver.getType(uri) ?: if (item.type == "video") "video/mp4" else "image/jpeg"
    val afd = (try { resolver.openAssetFileDescriptor(uri, "r") } catch (e: Exception) { null }) ?: return notFound()
    val len = afd.length
    val range = request.requestHeaders?.entries?.firstOrNull { it.key.equals("Range", true) }?.value
    if (range != null && len > 0) {
        val m = Regex("bytes=(\\d*)-(\\d*)").find(range)
        val a = m?.groupValues?.get(1).orEmpty()
        val b = m?.groupValues?.get(2).orEmpty()
        var start = a.toLongOrNull() ?: 0L
        var end = b.toLongOrNull() ?: (len - 1)
        if (a.isEmpty() && b.isNotEmpty()) { start = maxOf(0L, len - end); end = len - 1 }   // "bytes=-N": last N bytes
        if (end >= len) end = len - 1
        if (start > end) start = 0
        val stream = afd.createInputStream()
        skipFully(stream, start)
        val h = cors(mapOf(
            "Accept-Ranges" to "bytes",
            "Content-Range" to "bytes $start-$end/$len",
            "Content-Length" to (end - start + 1).toString()
        ))
        return WebResourceResponse(mime, null, 206, "Partial Content", h, Limited(stream, end - start + 1))
    }
    val h = cors(mapOf("Accept-Ranges" to "bytes"))
    if (len > 0) h["Content-Length"] = len.toString()
    return WebResourceResponse(mime, null, 200, "OK", h, afd.createInputStream())
}

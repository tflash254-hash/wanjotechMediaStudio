package com.wanjotech.mediastudio

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.content.pm.ApplicationInfo
import android.graphics.Color as AndroidColor
import android.os.Build
import android.os.Bundle
import android.os.Message
import android.provider.Settings
import android.view.ViewGroup
import android.widget.FrameLayout
import android.os.Handler
import android.os.Looper
import android.view.View
import android.webkit.PermissionRequest
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.ConsoleMessage
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.PanTool
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.wanjotech.mediastudio.camera.CameraProfileStore
import androidx.core.graphics.drawable.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

private val Accent = Color(0xFF8060FF)
private val Bg = Color(0xFF0B0D18)
private val Panel = Color(0xFF191D2D)
private val Live = Color(0xFF34D399)
private const val HOME_URL = "https://www.google.com"

object WebViewConfigurator {
    const val CHROME_UA =
        "Mozilla/5.0 (Linux; Android 14; SM-S928B) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

    fun configure(webView: WebView, customUa: String? = null) {
        val s = webView.settings
        s.javaScriptEnabled = true
        s.domStorageEnabled = true
        s.databaseEnabled = true
        s.setSupportMultipleWindows(true)
        s.javaScriptCanOpenWindowsAutomatically = true
        s.mediaPlaybackRequiresUserGesture = false
        s.allowContentAccess = true
        s.allowFileAccess = false
        s.cacheMode = WebSettings.LOAD_DEFAULT
        s.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
        s.userAgentString = customUa ?: CHROME_UA
        s.useWideViewPort = true
        s.loadWithOverviewMode = true
        s.setGeolocationEnabled(true)
        s.textZoom = 100
        if (Build.VERSION.SDK_INT >= 33) s.setAlgorithmicDarkeningAllowed(false)

        CookieManager.getInstance().apply {
            setAcceptCookie(true)
            setAcceptThirdPartyCookies(webView, true)
        }

        webView.setLayerType(View.LAYER_TYPE_HARDWARE, null)
        webView.overScrollMode = View.OVER_SCROLL_NEVER
        val debuggable = (webView.context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
        WebView.setWebContentsDebuggingEnabled(debuggable)
    }

    fun flushCookies() = runCatching { CookieManager.getInstance().flush() }
}

private val SITES = listOf(
    "Google" to "https://www.google.com",
    "Facebook" to "https://m.facebook.com",
    "Instagram" to "https://www.instagram.com",
    "TikTok" to "https://www.tiktok.com",
    "WhatsApp Web" to "https://web.whatsapp.com",
    "Telegram Web" to "https://web.telegram.org",
    "X (Twitter)" to "https://x.com",
    "Snapchat" to "https://web.snapchat.com",
    "Google Meet" to "https://meet.google.com",
    "Zoom (web)" to "https://zoom.us/wc",
    "YouTube" to "https://m.youtube.com",
    "Camera test" to "https://webcamtests.com"
)

class MainActivity : ComponentActivity() {
    private lateinit var state: VcamState
    private lateinit var holder: Holder
    private var pendingAudio: PermissionRequest? = null

    private val micLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val req = pendingAudio
        pendingAudio = null
        if (req != null) {
            if (granted) req.grant(arrayOf(PermissionRequest.RESOURCE_AUDIO_CAPTURE)) else req.deny()
        }
    }

    private var fileCb: android.webkit.ValueCallback<Array<android.net.Uri>>? = null
    private val fileLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        fileCb?.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(r.resultCode, r.data))
        fileCb = null
    }

    /** A website asked to pick a file to upload (photos on Facebook, for example). */
    fun chooseFile(cb: android.webkit.ValueCallback<Array<android.net.Uri>>, params: WebChromeClient.FileChooserParams): Boolean {
        fileCb?.onReceiveValue(null)
        fileCb = cb
        return try { fileLauncher.launch(params.createIntent()); true } catch (e: Exception) { fileCb = null; false }
    }

    private fun onMicRequest(req: PermissionRequest) {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            req.grant(arrayOf(PermissionRequest.RESOURCE_AUDIO_CAPTURE))
        } else {
            pendingAudio = req
            micLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val crashPrefs = getSharedPreferences("vcam_crash", Context.MODE_PRIVATE)
        val prevCrash = crashPrefs.getString("trace", null)
        if (prevCrash != null) crashPrefs.edit().remove("trace").apply()
        val prevHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            runCatching {
                val sw = java.io.StringWriter()
                e.printStackTrace(java.io.PrintWriter(sw))
                crashPrefs.edit().putString("trace", sw.toString().take(3500)).commit()
            }
            prevHandler?.uncaughtException(t, e)
        }
        Thread { runCatching { CameraProfileStore.get(this) } }.start()
        state = VcamState(this)
        holder = Holder(this, state) { onMicRequest(it) }
        runCatching { ChromeBridge.warm(this) }
        runCatching { HookController.init(this, state) {} }
        setContent {
            WatecApp(state, holder)
            var showCrash by remember { mutableStateOf(prevCrash != null) }
            if (showCrash && prevCrash != null) {
                AlertDialog(
                    onDismissRequest = { showCrash = false },
                    confirmButton = { TextButton(onClick = { showCrash = false }) { Text("OK") } },
                    title = { Text("Previous crash details") },
                    text = { Text(prevCrash, fontSize = 11.sp, modifier = Modifier.verticalScroll(rememberScrollState())) }
                )
            }
        }
        // Build the browser and the floating preview right after the first screen is up,
        // so "Open browser" is instant.
        Handler(Looper.getMainLooper()).postDelayed({ holder.warmUp() }, 400)
    }

    override fun onResume() {
        super.onResume()
        if (::holder.isInitialized) holder.resumeBrowser()
    }

    override fun onPause() {
        state.flush()
        WebViewConfigurator.flushCookies()
        super.onPause()
    }
}

/**
 * Owns the three web views and keeps them alive for the whole session, so switching screens never
 * rebuilds or reloads anything: the browser keeps its pages, and the previews open instantly.
 */
class Holder(
    private val activity: MainActivity,
    val state: VcamState,
    private val onMic: (PermissionRequest) -> Unit
) {
    private val main = Handler(Looper.getMainLooper())
    private val browserPrefs = activity.getSharedPreferences("vcam_browser", Context.MODE_PRIVATE)
    var browsed by mutableStateOf(false)
    var studioReady by mutableStateOf(false)
    var progress by mutableIntStateOf(0)
    var address by mutableStateOf("")

    val studio: WebView by lazy { makePreview(compact = false) { studioReady = true } }
    private var browserView: WebView? = null
    private val browserCreated get() = browserView != null
    val problems = androidx.compose.runtime.mutableStateListOf<String>()
    fun note(text: String) { main.post { if (problems.size >= 40) problems.removeAt(0); problems.add(text.take(220)) } }
    var browserGen by mutableIntStateOf(0)
    val browser: WebView get() = browserView ?: makeBrowser().also { browserView = it }

    // My sites (added from the page you are on), kept as "name|url" lines.
    var mySites by mutableStateOf(browserPrefs.getString("mySites", "")!!.lines().filter { it.contains("|") })
    fun addSite(name: String, url: String) {
        if (!url.startsWith("http") || mySites.any { it.substringAfter("|") == url }) return
        mySites = mySites + (name.replace("|", " ").ifBlank { url } + "|" + url)
        browserPrefs.edit().putString("mySites", mySites.joinToString("\n")).apply()
    }
    fun removeSite(line: String) {
        mySites = mySites - line
        browserPrefs.edit().putString("mySites", mySites.joinToString("\n")).apply()
    }

    fun warmUp() {
        browser
    }

    /** Re-send the current file to the studio preview that is about to be shown (edits may have changed meanwhile). */
    fun refreshPreviews(toBrowser: Boolean) {
        if (!toBrowser && studioReady) {
            studio.onResume()
            push(studio, state.current)
            main.postDelayed({ push(studio, state.current) }, 300)
        }
    }

    /** Keep the website's camera running: wake the browser and make the page redraw its feed. */
    fun resumeBrowser() {
        if (!browserCreated) return
        val kick = Runnable {
            browser.onResume()
            browser.resumeTimers()
            browser.requestLayout()
            browser.invalidate()
            browser.evaluateJavascript("window.__wjKick&&window.__wjKick()", null)
        }
        // The page may not be drawable the instant it is uncovered, so repeat a few times.
        kick.run()
        for (d in longArrayOf(250, 900, 2500)) main.postDelayed(kick, d)
    }

    /** Chrome-like identity (default) or the plain Android WebView one. */
    fun applyIdentity(web: WebView) {
        val dev = DeviceCatalog.byId(activity, state.selectedDeviceId)
        web.settings.userAgentString = when {
            dev != null -> dev.userAgent
            state.chromeIdentity -> WebViewConfigurator.CHROME_UA
            else -> WebSettings.getDefaultUserAgent(activity)
        }
    }

    private fun saveUrl(url: String) {
        if (url.startsWith("http")) browserPrefs.edit().putString("lastUrl", url).apply()
    }

    // ---- talking to the preview pages ----
    fun push(web: WebView, item: VItem?) {
        val js = if (item == null) "preview.show(null)" else "preview.show(${state.itemJson(item)})"
        web.evaluateJavascript(js, null)
    }

    fun pushOptions(web: WebView) {
        web.evaluateJavascript(
            "preview.options({mirror:${state.mirror},fit:'${if (state.fitCover) "cover" else "contain"}'})", null
        )
    }

    // ---- web view factories ----
    @SuppressLint("SetJavaScriptEnabled")
    private fun makePreview(compact: Boolean, onReady: () -> Unit): WebView = WebView(activity).apply {
        setBackgroundColor(0xFF0B0D18.toInt())
        settings.javaScriptEnabled = true
        settings.mediaPlaybackRequiresUserGesture = false
        settings.allowFileAccess = false
        isVerticalScrollBarEnabled = false
        addJavascriptInterface(PreviewBridge(state, { b -> main.post { b() } }, { onReady() }), "VcamNative")
        webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? =
                if (request.url.host == "vcam.local") serveVcam(activity, state, request, allowApp = true) else null
        }
        loadUrl("https://vcam.local/app/preview.html" + if (compact) "?compact=1" else "")
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun makeBrowser(): WebView {
        val profileJson = runCatching { DeviceCatalog.activeProfileJson(activity, state.selectedDeviceId) }.getOrDefault("{}")
        val rawScript = activity.assets.open("web/vcam.js").bufferedReader().use { it.readText() }
        val script = "window.__WJ_PROFILE=$profileJson;\n$rawScript"
        return WebView(activity).apply {
            WebViewConfigurator.configure(this)
            // Present as a normal phone Chrome (or selected device profile).
            applyIdentity(this)
            // Do not tell sites which app is browsing (WebView adds an X-Requested-With header by default,
            // and Facebook / Google answer it with a blocked or blank page).
            if (WebViewFeature.isFeatureSupported(WebViewFeature.REQUESTED_WITH_HEADER_ALLOW_LIST)) {
                runCatching { androidx.webkit.WebSettingsCompat.setRequestedWithHeaderOriginAllowList(settings, emptySet()) }
            }
            CookieManager.getInstance().setAcceptCookie(true)
            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
            settings.mediaPlaybackRequiresUserGesture = false
            settings.allowFileAccess = false
            settings.cacheMode = WebSettings.LOAD_DEFAULT
            settings.loadWithOverviewMode = true
            settings.setSupportZoom(true)              // pinch to zoom websites
            settings.builtInZoomControls = true
            settings.displayZoomControls = false
            isVerticalScrollBarEnabled = false
            addJavascriptInterface(SiteBridge(activity, state) { b -> main.post { b() } }, "VcamNative")
            val earlyScript = WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)
            if (earlyScript) WebViewCompat.addDocumentStartJavaScript(this, script, setOf("*"))
            webViewClient = object : WebViewClient() {
                override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? =
                    if (request.url.host == "vcam.local") serveVcam(activity, state, request, allowApp = false) else null

                override fun onPageFinished(view: WebView, url: String) { saveUrl(url); CookieManager.getInstance().flush() }

                // A heavy site can make Android kill the page's process: that is the black screen. Rebuild the browser.
                override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                    main.post {
                        val old = browserView
                        browserView = null
                        runCatching { old?.destroy() }
                        browserGen++
                    }
                    return true
                }

                override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) {
                    if (this@Holder.address != url) this@Holder.address = url
                }

                // Sites such as Facebook try to open their app (intent:// or fb://). An unknown scheme is what
                // leaves a blank page, so use the web fallback when there is one and never leave the browser.
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                    val u = request.url
                    val scheme = u.scheme ?: return false
                    if (scheme == "http" || scheme == "https" || scheme == "about" || scheme == "data" || scheme == "blob" || scheme == "file") return false
                    if (scheme == "intent") {
                        val fb = runCatching { Intent.parseUri(u.toString(), Intent.URI_INTENT_SCHEME).getStringExtra("browser_fallback_url") }.getOrNull()
                        if (fb != null && fb.startsWith("http")) view.loadUrl(fb)
                    }
                    return true
                }

                override fun onReceivedSslError(view: WebView, handler: android.webkit.SslErrorHandler, error: android.net.http.SslError) {
                    note("Certificate problem (page blocked): " + error.url + " - check the phone's date and time")
                    handler.cancel()
                }

                override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, resp: WebResourceResponse) {
                    if (resp.statusCode >= 400) note("HTTP " + resp.statusCode + " " + request.url.host + request.url.path)
                }

                override fun onReceivedError(view: WebView, request: WebResourceRequest, error: android.webkit.WebResourceError) {
                    if (!request.isForMainFrame) { note("Blocked/failed: " + request.url.host + " (" + error.description + ")"); return }
                    val u = request.url.toString()
                    val html = "<meta name=viewport content='width=device-width,initial-scale=1'><body style='font-family:sans-serif;background:#10121b;color:#fff;padding:24px'>" +
                        "<h3>This page could not be loaded</h3><p style='color:#aab'>" + error.description + "</p>" +
                        "<p><a style='color:#9877ff;font-size:18px' href='" + u.replace("'", "%27") + "'>Try again</a></p>"
                    view.loadDataWithBaseURL(u, html, "text/html", "utf-8", u)
                }

                override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                    this@Holder.address = url
                    main.post { problems.clear() }
                    if (!earlyScript) view.evaluateJavascript(script, null)   // older WebView: inject as soon as the page starts
                }
            }
            webChromeClient = object : WebChromeClient() {
                override fun onProgressChanged(view: WebView, newProgress: Int) {
                    // only report 5% steps so a busy page does not keep redrawing the app
                    if (newProgress == 100 || newProgress - this@Holder.progress >= 5 || newProgress < this@Holder.progress) this@Holder.progress = newProgress
                }

                override fun onConsoleMessage(m: ConsoleMessage): Boolean {
                    if (m.messageLevel() == ConsoleMessage.MessageLevel.ERROR) note("JS: " + m.message() + " (" + m.sourceId().substringAfterLast('/') + ":" + m.lineNumber() + ")")
                    return true
                }

                override fun onShowFileChooser(view: WebView, cb: android.webkit.ValueCallback<Array<android.net.Uri>>, params: WebChromeClient.FileChooserParams): Boolean =
                    activity.chooseFile(cb, params)

                override fun onCreateWindow(view: WebView, isDialog: Boolean, isUserGesture: Boolean, resultMsg: Message): Boolean {
                    val child = WebView(activity)
                    WebViewConfigurator.configure(child, view.settings.userAgentString)
                    val dlg = android.app.AlertDialog.Builder(activity)
                        .setView(child)
                        .setNegativeButton("Close") { d, _ -> d.dismiss(); child.destroy() }
                        .create()
                    child.webViewClient = object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(v: WebView, req: WebResourceRequest): Boolean {
                            val scheme = req.url.scheme ?: return false
                            return if (scheme == "http" || scheme == "https") false else true
                        }
                    }
                    child.webChromeClient = object : WebChromeClient() {
                        override fun onCloseWindow(window: WebView) { dlg.dismiss(); child.destroy() }
                    }
                    dlg.show()
                    (resultMsg.obj as WebView.WebViewTransport).webView = child
                    resultMsg.sendToTarget()
                    return true
                }

                override fun onPermissionRequest(request: PermissionRequest) {
                    // Only the microphone is ever allowed. The real camera is never opened by this app.
                    if (request.resources.contains(PermissionRequest.RESOURCE_AUDIO_CAPTURE)) onMic(request) else request.deny()
                }
            }
            // Open the last page you were on (Google the first time) right away, in the background.
            loadUrl(browserPrefs.getString("lastUrl", null) ?: HOME_URL)
        }
    }
}

/** e.g. "infinix503h.cam": this phone's make and model, so the app is easy to spot on a home screen. */
/** The browser engine this phone provides to the app (Chromium inside "Android System WebView" / Chrome). */
fun engineInfo(): String {
    val p = runCatching { WebView.getCurrentWebViewPackage() }.getOrNull()
    return if (p == null) "Browser engine: not found" else "Browser engine: " + p.packageName + " " + p.versionName
}

fun engineMajor(): Int = runCatching { WebView.getCurrentWebViewPackage()?.versionName?.substringBefore('.')?.toInt() }.getOrNull() ?: 0

private fun deviceTag(): String {
    val make = android.os.Build.MANUFACTURER.orEmpty().lowercase().filter { it.isLetterOrDigit() }
    val model = android.os.Build.MODEL.orEmpty().lowercase().filter { it.isLetterOrDigit() }
    val base = if (model.startsWith(make)) model else make + model
    return (base.ifEmpty { "phone" }) + ".cam"
}

private fun pinShortcut(ctx: Context, label: String) {
    runCatching {
        if (!androidx.core.content.pm.ShortcutManagerCompat.isRequestPinShortcutSupported(ctx)) return
        val launch = Intent(ctx, MainActivity::class.java).setAction(Intent.ACTION_MAIN)
        val info = androidx.core.content.pm.ShortcutInfoCompat.Builder(ctx, "watec-" + label)
            .setShortLabel(label).setLongLabel(label)
            .setIcon(androidx.core.graphics.drawable.IconCompat.createWithResource(ctx, R.mipmap.ic_launcher))
            .setIntent(launch).build()
        androidx.core.content.pm.ShortcutManagerCompat.requestPinShortcut(ctx, info, null)
    }
}

private fun versionName(ctx: Context): String = runCatching {
    ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName
}.getOrNull() ?: ""

@Composable
fun WatecApp(state: VcamState, holder: Holder) {
    var browsing by remember { mutableStateOf(false) }
    LaunchedEffect(browsing) {
        if (browsing) { holder.browsed = true; holder.resumeBrowser() }
        holder.refreshPreviews(browsing)
    }
    MaterialTheme(colorScheme = darkColorScheme(primary = Accent, background = Bg, surface = Panel)) {
        Scaffold(containerColor = Bg) { pad ->
            Box(Modifier.fillMaxSize().padding(pad)) {
                // The browser is never taken off the screen (that is what made the camera go grey).
                // The studio simply covers it, and uncovering it brings the page back exactly as it was.
                BrowserScreen(holder, state, active = browsing, onClose = { browsing = false })
                if (!browsing) {
                    StudioScreen(holder, state, onOpenBrowser = { browsing = true })
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------------
// Studio: load media, adjust it directly on the file, start the camera, open the browser
// ---------------------------------------------------------------------------------------------------
@Composable
fun StudioScreen(holder: Holder, state: VcamState, onOpenBrowser: () -> Unit) {
    val context = LocalContext.current
    val version = remember { versionName(context) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        val added = uris.map { uri ->
            runCatching {
                context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            val mime = context.contentResolver.getType(uri).orEmpty()
            uri.toString() to (if (mime.startsWith("video/")) "video" else "image")
        }
        state.add(added)
    }

    val web = holder.studio
    val cur = state.current
    LaunchedEffect(holder.studioReady, cur?.id) { if (holder.studioReady) holder.push(web, cur) }
    LaunchedEffect(holder.studioReady, state.mirror, state.fitCover) { if (holder.studioReady) holder.pushOptions(web) }

    Column(
        Modifier.fillMaxSize().background(Bg).pointerInput(Unit) { detectTapGestures { } }.padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("v$version", color = Color.White, fontSize = 19.sp)
                Text(engineInfo(), color = if (engineMajor() in 1..109) Color(0xFFFFB454) else Color.LightGray, fontSize = 12.sp, maxLines = 2)
                if (engineMajor() in 1..109) Text("This phone's browser engine is old, so modern sites (Facebook, TikTok, Instagram) show white pages. Update \"Android System WebView\" and \"Chrome\" in the Play Store.", color = Color(0xFFFFB454), fontSize = 12.sp)
                val activeProfile = remember(state.selectedDeviceId) { DeviceCatalog.byId(context, state.selectedDeviceId) }
                val meta by produceState(
                    MetaRows("device camera", android.os.Build.BRAND, android.os.Build.MODEL, "loading…", "—", false),
                    state.selectedDeviceId
                ) {
                    value = withContext(Dispatchers.IO) { MetadataBinder.resolve(context, activeProfile) }
                }
                Text(
                    "${meta.badge} · ${meta.brand} ${meta.model}",
                    color = if (meta.isSpoofed) Color(0xFF8AB4F8) else Color.LightGray,
                    fontSize = 12.sp, maxLines = 1
                )
                Text(
                    "${meta.cam} · IP ${meta.ip}",
                    color = if (meta.isSpoofed) Color(0xFF8AB4F8) else Color.Gray,
                    fontSize = 11.sp, maxLines = 1
                )
            }
            if (holder.browsed) {
                OutlinedButton(onClick = onOpenBrowser) { Text("Return to page", fontSize = 12.sp) }
            }
        }

        Card(
            modifier = Modifier.fillMaxWidth().weight(1f),
            shape = RoundedCornerShape(18.dp),
            colors = CardDefaults.cardColors(containerColor = Bg)
        ) {
            AndroidView(factory = { web }, modifier = Modifier.fillMaxSize())
        }

        if (state.items.isNotEmpty()) {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                itemsIndexed(state.items, key = { _, v -> v.id }) { i, item ->
                    Box(
                        Modifier.size(64.dp).clip(RoundedCornerShape(10.dp)).background(Panel)
                            .border(2.dp, if (i == state.index) Accent else Color.Transparent, RoundedCornerShape(10.dp))
                            .clickable { state.select(i) }
                    ) {
                        Thumb(item)
                        if (item.type == "video") {
                            Icon(Icons.Default.Videocam, null, tint = Color.White,
                                modifier = Modifier.align(Alignment.BottomStart).padding(3.dp).size(14.dp))
                        }
                        Icon(Icons.Default.Close, "Remove", tint = Color.White,
                            modifier = Modifier.align(Alignment.TopEnd).padding(2.dp).size(18.dp)
                                .background(Color(0x99000000), RoundedCornerShape(9.dp))
                                .clickable { state.remove(item.id) })
                    }
                }
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedButton(onClick = { picker.launch(arrayOf("image/*", "video/*")) }, modifier = Modifier.weight(1f)) {
                Icon(Icons.Default.Add, null)
                Spacer(Modifier.width(6.dp))
                Text("Load media")
            }
            IconButton(onClick = { state.step(-1) }, enabled = state.items.size > 1) {
                Icon(Icons.Default.SkipPrevious, "Previous", tint = Color.White)
            }
            Text(if (state.items.isEmpty()) "0 / 0" else "${state.index + 1} / ${state.items.size}", color = Color.LightGray, fontSize = 13.sp)
            IconButton(onClick = { state.step(1) }, enabled = state.items.size > 1) {
                Icon(Icons.Default.SkipNext, "Next", tint = Color.White)
            }
        }

        var showDevices by remember { mutableStateOf(false) }
        var showHookApps by remember { mutableStateOf(false) }
        val hookStore = remember { HookStore(context) }
        var hookedPkg by remember { mutableStateOf(hookStore.hookedPackage) }
        val activeDeviceLabel = remember(state.selectedDeviceId) {
            DeviceCatalog.byId(context, state.selectedDeviceId)?.label ?: "This phone"
        }

        if (showDevices) {
            val catalog = remember { DeviceCatalog.load(context) }
            AlertDialog(
                onDismissRequest = { showDevices = false },
                confirmButton = { TextButton(onClick = { showDevices = false }) { Text("Close") } },
                title = { Text("Device profile") },
                text = {
                    LazyColumn(Modifier.height(340.dp)) {
                        item {
                            Row(
                                Modifier.fillMaxWidth().clickable {
                                    state.changeSelectedDevice(null)
                                    NetworkIdentity.clear()
                                    holder.applyIdentity(holder.browser)
                                    val pj = DeviceCatalog.activeProfileJson(context, state.selectedDeviceId)
                                    holder.browser.evaluateJavascript("window.__WJ_PROFILE=$pj;", null)
                                    showDevices = false
                                }.padding(vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    (if (state.selectedDeviceId == null) "✓ " else "   ") + "This phone (Hardware)",
                                    color = if (state.selectedDeviceId == null) Accent else Color.White,
                                    fontSize = 14.sp
                                )
                            }
                        }
                        items(catalog, key = { it.id }) { dev ->
                            val selected = state.selectedDeviceId == dev.id
                            val cam = dev.cameras.firstOrNull()
                            Column(
                                Modifier.fillMaxWidth().clickable {
                                    state.changeSelectedDevice(dev.id)
                                    NetworkIdentity.apply(dev)
                                    holder.applyIdentity(holder.browser)
                                    val pj = DeviceCatalog.activeProfileJson(context, state.selectedDeviceId)
                                    holder.browser.evaluateJavascript("window.__WJ_PROFILE=$pj;", null)
                                    showDevices = false
                                }.padding(vertical = 8.dp)
                            ) {
                                Text(
                                    (if (selected) "✓ " else "   ") + dev.label + " (" + dev.model + ")",
                                    color = if (selected) Accent else Color.White,
                                    fontSize = 14.sp
                                )
                                if (cam != null) {
                                    Text(
                                        "     ${cam.width}x${cam.height} · ${cam.fps}fps · f/${cam.aperture} · ${cam.focalLength}mm",
                                        color = Color.LightGray, fontSize = 11.sp
                                    )
                                }
                            }
                        }
                    }
                }
            )
        }

        if (showHookApps) {
            val apps by produceState<List<HookableApp>>(emptyList(), showHookApps) {
                value = AppRepository(context).cameraApps()
            }
            AlertDialog(
                onDismissRequest = { showHookApps = false },
                confirmButton = { TextButton(onClick = { showHookApps = false }) { Text("Close") } },
                title = { Text("Camera apps") },
                text = {
                    if (apps.isEmpty()) {
                        Text("Loading installed camera apps…", fontSize = 13.sp)
                    } else {
                        LazyColumn(Modifier.height(360.dp)) {
                            items(apps, key = { it.pkg }) { app ->
                                val isHooked = hookedPkg == app.pkg
                                Row(
                                    Modifier.fillMaxWidth().padding(vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    val bmp = remember(app.pkg) { app.icon.toBitmap(72, 72).asImageBitmap() }
                                    Image(bmp, null, Modifier.size(34.dp).clip(RoundedCornerShape(8.dp)))
                                    Spacer(Modifier.width(10.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text(app.label, fontSize = 13.sp, maxLines = 1)
                                        Text(app.pkg, fontSize = 10.sp, color = Color.Gray, maxLines = 1)
                                    }
                                    Spacer(Modifier.width(6.dp))
                                    Button(
                                        onClick = {
                                            if (isHooked) {
                                                HookController.unhook(context)
                                                hookedPkg = null
                                            } else {
                                                if (!Settings.canDrawOverlays(context)) {
                                                    val perm = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}"))
                                                    runCatching { context.startActivity(perm) }
                                                } else {
                                                    if (!ForegroundWatcher.hasUsageAccess(context)) {
                                                        runCatching { context.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) }
                                                    }
                                                    runCatching { holder.browser.onPause() }
                                                    HookController.hook(context, app.pkg, launchApp = true)
                                                    hookedPkg = app.pkg
                                                    showHookApps = false
                                                }
                                            }
                                        },
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = if (isHooked) Color(0xFFB3261E) else Accent
                                        )
                                    ) {
                                        Text(if (isHooked) "Unhook" else "Hook", fontSize = 12.sp)
                                    }
                                }
                            }
                        }
                    }
                }
            )
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            OutlinedButton(onClick = { showDevices = true }, modifier = Modifier.weight(1f)) {
                Text("Choose device: $activeDeviceLabel", fontSize = 12.sp, maxLines = 1)
            }
            OutlinedButton(onClick = { showHookApps = true }, modifier = Modifier.weight(1f)) {
                Text(if (hookedPkg != null) "Connected (Hooked)" else "Connect to app", fontSize = 12.sp, maxLines = 1)
            }
        }

        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = false, onClick = { pinShortcut(context, deviceTag()) }, label = { Text("Pin " + deviceTag()) })
            FilterChip(selected = state.mirror, onClick = { state.changeMirror(!state.mirror) }, label = { Text("Mirror") })
            FilterChip(selected = !state.fitCover, onClick = { state.changeFit(!state.fitCover) }, label = { Text("Whole image") })
            FilterChip(selected = state.loop, onClick = { state.changeLoop(!state.loop) }, label = { Text("Loop videos") })
        }

        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(10.dp).clip(RoundedCornerShape(5.dp)).background(if (state.enabled) Live else Color.Gray))
            Text(
                if (state.enabled) "  Virtual camera is ON" else "  Virtual camera is OFF",
                color = Color.LightGray, fontSize = 13.sp
            )
        }

        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(
                onClick = { state.turnCamera(!state.enabled) },
                enabled = state.items.isNotEmpty() || state.enabled,
                modifier = Modifier.weight(1f).height(52.dp),
                colors = ButtonDefaults.buttonColors(containerColor = if (state.enabled) Color(0xFFB3261E) else Accent)
            ) {
                Icon(if (state.enabled) Icons.Default.Stop else Icons.Default.PlayArrow, null)
                Spacer(Modifier.width(6.dp))
                Text(if (state.enabled) "Stop camera" else "Start camera", fontSize = 15.sp)
            }
            Button(
                onClick = {
                    val url = holder.address.ifBlank { HOME_URL }
                    ChromeBridge.open(context, android.net.Uri.parse(url))
                },
                modifier = Modifier.weight(1f).height(52.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF1A73E8))
            ) {
                Icon(Icons.Default.Language, null, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(6.dp))
                Text("Open Chrome", fontSize = 15.sp)
            }
        }

        OutlinedButton(onClick = onOpenBrowser, modifier = Modifier.fillMaxWidth().height(42.dp)) {
            Text(if (holder.browsed) "Return to in-app virtual browser" else "Open in-app virtual browser", fontSize = 13.sp)
        }
    }
}

@Composable
fun Thumb(item: VItem) {
    val context = LocalContext.current
    val bmp by produceState<Bitmap?>(null, item.uri) {
        value = withContext(Dispatchers.IO) { loadThumb(context, item) }
    }
    val b = bmp
    if (b != null) {
        Image(b.asImageBitmap(), null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
    }
}

private fun loadThumb(ctx: Context, item: VItem): Bitmap? = runCatching {
    val uri = Uri.parse(item.uri)
    if (item.type == "video") {
        val r = MediaMetadataRetriever()
        try {
            r.setDataSource(ctx, uri)
            r.getFrameAtTime(500_000)
        } finally {
            r.release()
        }
    } else {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        var sample = 1
        while (bounds.outWidth / sample > 400) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
    }
}.getOrNull()

// ---------------------------------------------------------------------------------------------------
// Browser: every page opened here sees the loaded media as its camera
// ---------------------------------------------------------------------------------------------------
private fun navigate(web: WebView, input: String) {
    val t = input.trim()
    if (t.isEmpty()) return
    val url = when {
        t.startsWith("http://") || t.startsWith("https://") -> t
        t.contains(' ') || !t.contains('.') -> "https://www.google.com/search?q=" + Uri.encode(t)
        else -> "https://$t"
    }
    web.loadUrl(url)
}

@Composable
fun BrowserScreen(holder: Holder, state: VcamState, active: Boolean, onClose: () -> Unit) {
    val gen = holder.browserGen
    val web = holder.browser
    var menu by remember { mutableStateOf(false) }
    var showProblems by remember { mutableStateOf(false) }
    if (showProblems) AlertDialog(
        onDismissRequest = { showProblems = false },
        confirmButton = { TextButton(onClick = { showProblems = false }) { Text("Close") } },
        title = { Text("Page problems") },
        text = { Text(engineInfo() + "\n\n" + (if (holder.problems.isEmpty()) "Nothing recorded for this page." else holder.problems.joinToString("\n\n")), fontSize = 12.sp, modifier = Modifier.verticalScroll(rememberScrollState())) }
    )
    var text by remember { mutableStateOf(holder.address) }

    LaunchedEffect(holder.address) { if (holder.address.isNotEmpty()) text = holder.address }
    BackHandler(enabled = active) { if (web.canGoBack()) web.goBack() else onClose() }

    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().background(Panel).padding(horizontal = 4.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onClose) { Icon(Icons.Default.Home, "Back to studio", tint = Color.White) }
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                singleLine = true,
                modifier = Modifier.weight(1f),
                textStyle = TextStyle(fontSize = 13.sp, color = Color.White),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions(onGo = { navigate(web, text) })
            )
            IconButton(onClick = { web.reload() }) { Icon(Icons.Default.Refresh, "Refresh page", tint = Color.White) }
            IconButton(onClick = {
                val u = web.url ?: HOME_URL
                ChromeBridge.open(web.context, android.net.Uri.parse(u))
            }) { Icon(Icons.Default.Language, "Open in Chrome", tint = Color(0xFF8AB4F8)) }
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Default.Language, "Sites", tint = Color.White) }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    for ((name, url) in SITES) DropdownMenuItem(text = { Text(name) }, onClick = { menu = false; navigate(web, url) })
                    for (line in holder.mySites) DropdownMenuItem(
                        text = { Text(line.substringBefore("|")) },
                        onClick = { menu = false; navigate(web, line.substringAfter("|")) }
                    )
                    DropdownMenuItem(
                        text = { Text(if (state.plainMode) "Camera script: OFF (plain browsing) \u2013 tap to turn on" else "Camera script: on \u2013 tap for plain browsing") },
                        onClick = { menu = false; state.changePlain(!state.plainMode); web.reload() }
                    )
                    DropdownMenuItem(
                        text = { Text(if (state.chromeIdentity) "Browser identity: Chrome \u2013 tap for WebView" else "Browser identity: WebView \u2013 tap for Chrome") },
                        onClick = { menu = false; state.changeIdentity(!state.chromeIdentity); holder.applyIdentity(web); web.reload() }
                    )
                    DropdownMenuItem(text = { Text("Page problems (" + holder.problems.size + ")") }, onClick = { menu = false; showProblems = true })
                    DropdownMenuItem(text = { Text("Open this page in Chrome") }, onClick = {
                        menu = false
                        val u = web.url ?: return@DropdownMenuItem
                        ChromeBridge.open(web.context, android.net.Uri.parse(u))
                    })
                    DropdownMenuItem(text = { Text("+ Add this page to my sites") }, onClick = {
                        menu = false
                        holder.addSite(web.title ?: "", web.url ?: "")
                    })
                    if (holder.mySites.isNotEmpty()) DropdownMenuItem(text = { Text("Remove last added site") }, onClick = {
                        menu = false
                        holder.mySites.lastOrNull()?.let { holder.removeSite(it) }
                    })
                }
            }
        }
        if (holder.progress in 1..99) {
            LinearProgressIndicator(progress = { holder.progress / 100f }, modifier = Modifier.fillMaxWidth().height(2.dp))
        } else {
            Spacer(Modifier.height(2.dp))
        }

        Box(Modifier.weight(1f).fillMaxWidth()) {
            key(gen) { AndroidView(factory = { web }, modifier = Modifier.fillMaxSize()) }

            Row(
                Modifier.align(Alignment.BottomCenter).padding(10.dp)
                    .background(Color(0xEE11131A), RoundedCornerShape(28.dp)).padding(horizontal = 4.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = { state.turnCamera(!state.enabled) }) {
                    Icon(
                        if (state.enabled) Icons.Default.Stop else Icons.Default.PlayArrow,
                        if (state.enabled) "Stop camera" else "Start camera",
                        tint = if (state.enabled) Live else Color.White
                    )
                }
                IconButton(onClick = { state.step(-1) }, enabled = state.items.size > 1) {
                    Icon(Icons.Default.SkipPrevious, "Previous", tint = Color.White)
                }
                Text(if (state.items.isEmpty()) "0/0" else "${state.index + 1}/${state.items.size}", color = Color.White, fontSize = 12.sp)
                IconButton(onClick = { state.step(1) }, enabled = state.items.size > 1) {
                    Icon(Icons.Default.SkipNext, "Next", tint = Color.White)
                }
                IconButton(onClick = {
                    val on = !state.pin
                    state.changePin(on)
                    if (on) { state.changeShowBox(true); web.evaluateJavascript("window.__wjPoke&&window.__wjPoke()", null) }
                }) {
                    Icon(Icons.Default.Visibility, "Show preview on this page", tint = if (state.pin) Accent else Color.White)
                }
                IconButton(onClick = {
                    state.changeTouch(!state.touchAdjust)
                    web.evaluateJavascript("window.__wjPoke&&window.__wjPoke()", null)
                }) {
                    Icon(Icons.Default.PanTool, "Touch adjust", tint = if (state.touchAdjust) Accent else Color.White)
                }
            }
        }
    }
}

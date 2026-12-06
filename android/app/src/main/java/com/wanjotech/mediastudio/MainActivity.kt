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
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.webkit.PermissionRequest
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.PanTool
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

private val Accent = Color(0xFF8060FF)
private val Bg = Color(0xFF0B0D18)
private val Panel = Color(0xFF191D2D)
private val Live = Color(0xFF34D399)
private const val HOME_URL = "https://www.google.com"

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
        state = VcamState(this)
        holder = Holder(this, state) { onMicRequest(it) }
        setContent { WatecApp(state, holder) }
        // Build the browser and the floating preview right after the first screen is up,
        // so "Open browser" is instant.
        Handler(Looper.getMainLooper()).postDelayed({ holder.warmUp() }, 400)
    }

    override fun onPause() {
        state.flush()
        super.onPause()
    }
}

/**
 * Owns the three web views and keeps them alive for the whole session, so switching screens never
 * rebuilds or reloads anything: the browser keeps its pages, and the previews open instantly.
 */
class Holder(
    private val activity: ComponentActivity,
    val state: VcamState,
    private val onMic: (PermissionRequest) -> Unit
) {
    private val main = Handler(Looper.getMainLooper())
    private val browserPrefs = activity.getSharedPreferences("vcam_browser", Context.MODE_PRIVATE)
    var browsed by mutableStateOf(false)
    var studioReady by mutableStateOf(false)
    var boxReady by mutableStateOf(false)
    var progress by mutableIntStateOf(0)
    var address by mutableStateOf("")

    val studio: WebView by lazy { makePreview(compact = false) { studioReady = true } }
    val box: WebView by lazy { makePreview(compact = true) { boxReady = true } }
    val browser: WebView by lazy { makeBrowser() }

    fun warmUp() {
        browser
        box
    }

    /** Re-send the current file to the preview that is about to be shown (edits may have changed meanwhile). */
    fun refreshPreviews(toBrowser: Boolean) {
        val cur = state.current
        if (toBrowser) { if (boxReady) push(box, cur) } else { if (studioReady) push(studio, cur) }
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

    fun pushFrame(web: WebView, ratio: Float) {
        web.evaluateJavascript("preview.frame($ratio)", null)
    }

    // Touch gestures over the website arrive many times a second: merge them and send one update per frame.
    private var gx = 0f
    private var gy = 0f
    private var gs = 1f
    private var ga = 0f
    private var gestureQueued = false

    fun gesture(fx: Float, fy: Float, scale: Float, angle: Float) {
        gx += fx; gy += fy; gs *= scale; ga += angle
        if (gestureQueued) return
        gestureQueued = true
        main.postDelayed({
            gestureQueued = false
            box.evaluateJavascript("preview.gesture($gx,$gy,$gs,$ga)", null)
            gx = 0f; gy = 0f; gs = 1f; ga = 0f
        }, 16)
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
        val script = activity.assets.open("web/vcam.js").bufferedReader().use { it.readText() }
        return WebView(activity).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.mediaPlaybackRequiresUserGesture = false
            settings.allowFileAccess = false
            settings.cacheMode = WebSettings.LOAD_DEFAULT
            settings.loadWithOverviewMode = true
            settings.setSupportZoom(true)              // pinch to zoom websites
            settings.builtInZoomControls = true
            settings.displayZoomControls = false
            isVerticalScrollBarEnabled = false
            setLayerType(View.LAYER_TYPE_HARDWARE, null)
            addJavascriptInterface(SiteBridge(state) { b -> main.post { b() } }, "VcamNative")
            val earlyScript = WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)
            if (earlyScript) WebViewCompat.addDocumentStartJavaScript(this, script, setOf("*"))
            webViewClient = object : WebViewClient() {
                override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? =
                    if (request.url.host == "vcam.local") serveVcam(activity, state, request, allowApp = false) else null

                override fun onPageFinished(view: WebView, url: String) { saveUrl(url) }

                override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) {
                    saveUrl(url)
                    this@Holder.address = url
                }

                override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                    this@Holder.address = url
                    if (!earlyScript) view.evaluateJavascript(script, null)   // older WebView: inject as soon as the page starts
                }
            }
            webChromeClient = object : WebChromeClient() {
                override fun onProgressChanged(view: WebView, newProgress: Int) { this@Holder.progress = newProgress }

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

private fun versionName(ctx: Context): String = runCatching {
    ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName
}.getOrNull() ?: ""

@Composable
fun WatecApp(state: VcamState, holder: Holder) {
    var browsing by remember { mutableStateOf(false) }
    LaunchedEffect(browsing) {
        if (browsing) holder.browsed = true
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
            Icon(Icons.Default.CameraAlt, null, tint = Color(0xFF9877FF), modifier = Modifier.size(30.dp))
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text("Watec VCamPro  v$version", color = Color.White, fontSize = 19.sp)
                Text("Virtual camera for the built-in browser", color = Color.LightGray, fontSize = 12.sp)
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

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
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
            OutlinedButton(onClick = onOpenBrowser, modifier = Modifier.weight(1f).height(52.dp)) {
                Text(if (holder.browsed) "Return to browser" else "Open browser", fontSize = 15.sp)
            }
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
    val web = holder.browser
    var showBox by remember { mutableStateOf(true) }
    var touchAdjust by remember { mutableStateOf(false) }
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
        }
        if (holder.progress in 1..99) {
            LinearProgressIndicator(progress = { holder.progress / 100f }, modifier = Modifier.fillMaxWidth().height(2.dp))
        } else {
            Spacer(Modifier.height(2.dp))
        }

        Box(Modifier.weight(1f).fillMaxWidth()) {
            AndroidView(factory = { web }, modifier = Modifier.fillMaxSize())

            // While "touch adjust" is on, finger gestures over the site move / zoom / rotate the file.
            if (touchAdjust) {
                Box(
                    Modifier.fillMaxSize()
                        .background(Color(0x148060FF))
                        .border(2.dp, Accent)
                        .pointerInput(Unit) {
                            detectTransformGestures { _, pan, zoom, rotation ->
                                holder.gesture(pan.x / size.width, pan.y / size.height, zoom, rotation)
                            }
                        }
                )
            }

            if (showBox) FloatingPreview(holder, state, onClose = { showBox = false })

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
                IconButton(onClick = { showBox = !showBox }) {
                    Icon(Icons.Default.Visibility, "Preview box", tint = if (showBox) Accent else Color.White)
                }
                IconButton(onClick = { touchAdjust = !touchAdjust }) {
                    Icon(Icons.Default.PanTool, "Touch adjust", tint = if (touchAdjust) Accent else Color.White)
                }
            }
        }
    }
}

/**
 * The floating preview. Its shape follows the website's camera box exactly, so what you frame here
 * is what the site captures. Drag the title bar to move it; drag, pinch and twist inside to position the file.
 */
@Composable
fun FloatingPreview(holder: Holder, state: VcamState, onClose: () -> Unit) {
    val web = holder.box
    val cur = state.current
    var off by remember { mutableStateOf(IntOffset(24, 24)) }
    var level by remember { mutableIntStateOf(1) }

    LaunchedEffect(holder.boxReady, cur?.id) { if (holder.boxReady) holder.push(web, cur) }
    LaunchedEffect(holder.boxReady, state.mirror, state.fitCover) { if (holder.boxReady) holder.pushOptions(web) }
    LaunchedEffect(holder.boxReady, state.siteRatio, state.matchSite) {
        if (holder.boxReady) holder.pushFrame(web, if (state.matchSite) state.siteRatio else 0f)
    }

    val ratio = (if (state.siteRatio > 0.2f) state.siteRatio else 16f / 9f).coerceIn(0.4f, 2.5f)
    val base = listOf(150, 210, 290)[level]
    val boxHeight = (base / ratio).coerceAtMost(380f)

    Column(
        Modifier.offset { off }.width(base.dp).clip(RoundedCornerShape(12.dp)).background(Panel)
            .border(1.dp, Accent, RoundedCornerShape(12.dp))
    ) {
        Row(
            Modifier.fillMaxWidth().height(32.dp)
                .pointerInput(Unit) {
                    detectDragGestures { change, drag ->
                        change.consume()
                        off = IntOffset(off.x + drag.x.roundToInt(), off.y + drag.y.roundToInt())
                    }
                }
                .padding(start = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                if (state.matchSite && state.siteRatio > 0f) "Site frame" else "Preview",
                color = Color.White, fontSize = 11.sp, modifier = Modifier.weight(1f)
            )
            Icon(Icons.Default.Refresh, "Refresh feed", tint = Color.White,
                modifier = Modifier.size(26.dp).clickable { state.refreshFeed() }.padding(4.dp))
            Text(
                listOf("S", "M", "L")[level], fontSize = 12.sp, color = Color.White,
                modifier = Modifier.clickable { level = (level + 1) % 3 }.padding(horizontal = 6.dp, vertical = 6.dp)
            )
            Icon(Icons.Default.Close, "Hide preview", tint = Color.White,
                modifier = Modifier.size(26.dp).clickable { onClose() }.padding(4.dp))
        }
        AndroidView(factory = { web }, modifier = Modifier.fillMaxWidth().height(boxHeight.dp))
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 4.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Tool("\u21BA 90") { web.evaluateJavascript("preview.rotate(-1)", null) }
            Tool("\u21BB 90") { web.evaluateJavascript("preview.rotate(1)", null) }
            Tool("Flip \u21C6") { web.evaluateJavascript("preview.flip('x')", null) }
            Tool("Flip \u21C5") { web.evaluateJavascript("preview.flip('y')", null) }
            Tool("Zoom +") { web.evaluateJavascript("preview.zoom(1.2)", null) }
            Tool("Zoom \u2212") { web.evaluateJavascript("preview.zoom(0.83)", null) }
            Tool("Mirror", on = state.mirror) { state.changeMirror(!state.mirror) }
            Tool("Reset") { web.evaluateJavascript("preview.reset()", null) }
        }
    }
}

@Composable
private fun Tool(label: String, on: Boolean = false, onClick: () -> Unit) {
    Text(
        label, color = Color.White, fontSize = 12.sp,
        modifier = Modifier.clip(RoundedCornerShape(8.dp))
            .background(if (on) Accent else Color(0xFF262C44))
            .clickable { onClick() }
            .padding(horizontal = 9.dp, vertical = 6.dp)
    )
}

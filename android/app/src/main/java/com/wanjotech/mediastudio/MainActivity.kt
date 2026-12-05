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
import android.webkit.PermissionRequest
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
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
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val Accent = Color(0xFF8060FF)
private val Bg = Color(0xFF0B0D18)
private val Panel = Color(0xFF191D2D)
private const val HOME_URL = "https://www.google.com"

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val state = VcamState(this)
        setContent { WanjotechApp(state) }
    }
}

@Composable
fun WanjotechApp(state: VcamState) {
    var browsing by remember { mutableStateOf(false) }
    MaterialTheme(colorScheme = darkColorScheme(primary = Accent, background = Bg, surface = Panel)) {
        Scaffold(containerColor = Bg) { pad ->
            Box(Modifier.fillMaxSize().padding(pad)) {
                if (browsing) {
                    BrowserScreen(state, onExit = { state.turnCamera(false); browsing = false })
                } else {
                    StudioScreen(state, onStart = { state.turnCamera(true); browsing = true })
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------------
// Studio: load media, adjust it directly on the file, then start the camera
// ---------------------------------------------------------------------------------------------------
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun StudioScreen(state: VcamState, onStart: () -> Unit) {
    val context = LocalContext.current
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

    val main = remember { Handler(Looper.getMainLooper()) }
    val web = remember {
        WebView(context).apply {
            setBackgroundColor(android.graphics.Color.parseColor("#0B0D18"))
            settings.javaScriptEnabled = true
            settings.mediaPlaybackRequiresUserGesture = false
            settings.allowFileAccess = false
            addJavascriptInterface(PreviewBridge(state) { block -> main.post { block() } }, "VcamNative")
            webViewClient = object : WebViewClient() {
                override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? =
                    if (request.url.host == "vcam.local") serveVcam(context, state, request, allowApp = true) else null
            }
            loadUrl("https://vcam.local/app/preview.html")
        }
    }
    DisposableEffect(Unit) { onDispose { state.previewReady = false; web.destroy() } }

    // Show the selected file in the preview whenever the selection changes.
    val cur = state.current
    LaunchedEffect(state.previewReady, cur?.id) {
        if (state.previewReady) {
            val js = if (cur == null) "preview.show(null)" else "preview.show(${state.itemJson(cur)})"
            web.evaluateJavascript(js, null)
        }
    }
    LaunchedEffect(state.previewReady, state.mirror, state.fitCover) {
        if (state.previewReady) {
            web.evaluateJavascript(
                "preview.options({mirror:${state.mirror},fit:'${if (state.fitCover) "cover" else "contain"}'})", null
            )
        }
    }

    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.CameraAlt, null, tint = Color(0xFF9877FF), modifier = Modifier.size(30.dp))
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text("Wanjotech Media Studio", color = Color.White, fontSize = 19.sp)
                Text("Virtual camera for the in-app browser", color = Color.LightGray, fontSize = 12.sp)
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

        Button(
            onClick = onStart,
            enabled = state.items.isNotEmpty(),
            modifier = Modifier.fillMaxWidth().height(52.dp),
            colors = ButtonDefaults.buttonColors(containerColor = Accent)
        ) {
            Icon(Icons.Default.PlayArrow, null)
            Spacer(Modifier.width(8.dp))
            Text("Start camera in browser", fontSize = 16.sp)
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
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun BrowserScreen(state: VcamState, onExit: () -> Unit) {
    val context = LocalContext.current
    var pendingAudio by remember { mutableStateOf<PermissionRequest?>(null) }
    var address by remember { mutableStateOf(HOME_URL) }

    val micLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val req = pendingAudio
        pendingAudio = null
        if (req != null) {
            if (granted) req.grant(arrayOf(PermissionRequest.RESOURCE_AUDIO_CAPTURE)) else req.deny()
        }
    }

    val script = remember { context.assets.open("web/vcam.js").bufferedReader().use { it.readText() } }
    val web = remember {
        WebView(context).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.mediaPlaybackRequiresUserGesture = false
            settings.allowFileAccess = false
            addJavascriptInterface(SiteBridge(state), "VcamNative")
            val earlyScript = WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)
            if (earlyScript) WebViewCompat.addDocumentStartJavaScript(this, script, setOf("*"))
            webViewClient = object : WebViewClient() {
                override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? =
                    if (request.url.host == "vcam.local") serveVcam(context, state, request, allowApp = false) else null

                override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                    address = url
                    if (!earlyScript) view.evaluateJavascript(script, null)   // older WebView: inject as soon as the page starts
                }
            }
            webChromeClient = object : WebChromeClient() {
                override fun onPermissionRequest(request: PermissionRequest) {
                    // Only the microphone is ever allowed. The real camera is never opened by this app.
                    val wantsMic = request.resources.contains(PermissionRequest.RESOURCE_AUDIO_CAPTURE)
                    if (!wantsMic) { request.deny(); return }
                    if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                        request.grant(arrayOf(PermissionRequest.RESOURCE_AUDIO_CAPTURE))
                    } else {
                        pendingAudio = request
                        micLauncher.launch(Manifest.permission.RECORD_AUDIO)
                    }
                }
            }
            loadUrl(HOME_URL)
        }
    }
    DisposableEffect(Unit) { onDispose { web.destroy() } }

    BackHandler { if (web.canGoBack()) web.goBack() else onExit() }

    fun go() {
        val t = address.trim()
        if (t.isEmpty()) return
        val url = when {
            t.startsWith("http://") || t.startsWith("https://") -> t
            t.contains(' ') || !t.contains('.') -> "https://www.google.com/search?q=" + Uri.encode(t)
            else -> "https://$t"
        }
        web.loadUrl(url)
    }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().background(Panel).padding(horizontal = 6.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onExit) { Icon(Icons.Default.ArrowBack, "Back to studio", tint = Color.White) }
            OutlinedTextField(
                value = address,
                onValueChange = { address = it },
                singleLine = true,
                modifier = Modifier.weight(1f),
                textStyle = androidx.compose.ui.text.TextStyle(fontSize = 13.sp, color = Color.White)
            )
            Spacer(Modifier.width(6.dp))
            Button(onClick = { go() }) { Text("Go") }
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            AndroidView(factory = { web }, modifier = Modifier.fillMaxSize())
            Row(
                Modifier.align(Alignment.BottomCenter).padding(12.dp)
                    .background(Color(0xEE11131A), RoundedCornerShape(28.dp)).padding(horizontal = 6.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(Modifier.padding(start = 8.dp).size(9.dp).clip(RoundedCornerShape(5.dp))
                    .background(if (state.enabled) Color(0xFF34D399) else Color.Gray))
                Text(if (state.enabled) "  CAM ON" else "  CAM OFF", color = Color.White, fontSize = 12.sp)
                IconButton(onClick = { state.step(-1) }, enabled = state.items.size > 1) {
                    Icon(Icons.Default.SkipPrevious, "Previous", tint = Color.White)
                }
                Text(if (state.items.isEmpty()) "0 / 0" else "${state.index + 1} / ${state.items.size}", color = Color.White, fontSize = 13.sp)
                IconButton(onClick = { state.step(1) }, enabled = state.items.size > 1) {
                    Icon(Icons.Default.SkipNext, "Next", tint = Color.White)
                }
                IconButton(onClick = { state.turnCamera(!state.enabled); web.reload() }) {
                    Icon(if (state.enabled) Icons.Default.Stop else Icons.Default.PlayArrow,
                        if (state.enabled) "Stop camera" else "Start camera", tint = Color.White)
                }
            }
        }
    }
}

package com.wanjotech.mediastudio

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.WindowManager
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import org.json.JSONObject

class OverlayService : Service() {
    private lateinit var wm: WindowManager
    private var root: LinearLayout? = null
    private var previewWeb: WebView? = null
    private val main = Handler(Looper.getMainLooper())
    private var sizeLevel = 1 // 0=S, 1=M, 2=L

    @SuppressLint("SetJavaScriptEnabled", "ClickableViewAccessibility")
    override fun onCreate() {
        super.onCreate()
        running = true
        val notif = buildNotification()
        runCatching {
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(2, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            } else {
                startForeground(2, notif)
            }
        }.onFailure {
            runCatching { startForeground(2, notif) }
        }

        if (!Settings.canDrawOverlays(this)) {
            stopSelf()
            return
        }

        runCatching {
            wm = getSystemService(WindowManager::class.java)
            val state = HookController.activeState ?: VcamState(this).also { HookController.activeState = it }
            val dp = resources.displayMetrics.density
            fun px(d: Int) = (d * dp).toInt()

            val container = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(px(8), px(6), px(8), px(8))
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#EC191D2D"))
                    cornerRadius = px(12).toFloat()
                    setStroke(px(1), Color.parseColor("#8060FF"))
                }
            }

            // Header row: Metadata + Size (S/M/L) + Close (Unhook)
            val header = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, 0, 0, px(4))
            }

            val dev = DeviceCatalog.byId(this, state.selectedDeviceId)
            val meta = MetadataBinder.resolve(this, dev)
            val metaView = TextView(this).apply {
                text = "${meta.badge} · ${meta.model}\n${meta.cam}"
                setTextColor(if (meta.isSpoofed) Color.parseColor("#8AB4F8") else Color.LTGRAY)
                textSize = 10f
                maxLines = 2
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }

            fun smallBtn(label: String, bgHex: String, onClick: () -> Unit): Button = Button(this).apply {
                text = label
                textSize = 10f
                isAllCaps = false
                minWidth = 0
                minimumWidth = 0
                minHeight = 0
                minimumHeight = 0
                setTextColor(Color.WHITE)
                setPadding(px(7), px(4), px(7), px(4))
                background = GradientDrawable().apply {
                    setColor(Color.parseColor(bgHex))
                    cornerRadius = px(7).toFloat()
                }
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(px(2), px(2), px(2), px(2)) }
                setOnClickListener { onClick() }
            }

            val widths = intArrayOf(px(180), px(240), px(300))
            val heights = intArrayOf(px(120), px(160), px(200))

            var webViewRef: WebView? = null
            val sizeBtn = smallBtn("M", "#262C44") {}
            sizeBtn.setOnClickListener {
                sizeLevel = (sizeLevel + 1) % 3
                sizeBtn.text = arrayOf("S", "M", "L")[sizeLevel]
                webViewRef?.layoutParams = LinearLayout.LayoutParams(widths[sizeLevel], heights[sizeLevel]).apply {
                    gravity = Gravity.CENTER_HORIZONTAL
                }
            }
            val closeBtn = smallBtn("✕", "#B3261E") {
                HookController.unhook(this)
                stopSelf()
            }

            header.addView(metaView)
            header.addView(sizeBtn)
            header.addView(closeBtn)
            container.addView(header)

            fun pushPreview() {
                val cur = state.current
                val js = if (cur == null) "preview.show(null)" else "preview.show(${state.itemJson(cur)})"
                previewWeb?.evaluateJavascript(js, null)
                previewWeb?.evaluateJavascript(
                    "preview.options({mirror:${state.mirror},fit:'${if (state.fitCover) "cover" else "contain"}'})",
                    null
                )
            }

            val webAdded = runCatching {
                val web = WebView(this).apply {
                    setBackgroundColor(Color.BLACK)
                    settings.javaScriptEnabled = true
                    settings.mediaPlaybackRequiresUserGesture = false
                    settings.allowFileAccess = false
                    addJavascriptInterface(PreviewBridge(state, { b -> main.post { b() } }, { pushPreview() }), "VcamNative")
                    webViewClient = object : WebViewClient() {
                        override fun shouldInterceptRequest(view: WebView, req: WebResourceRequest): WebResourceResponse? =
                            if (req.url.host == "vcam.local") serveVcam(this@OverlayService, state, req, allowApp = true) else null
                    }
                    loadUrl("https://vcam.local/app/preview.html?compact=1")
                }
                previewWeb = web
                webViewRef = web
                container.addView(web, LinearLayout.LayoutParams(widths[sizeLevel], heights[sizeLevel]).apply {
                    gravity = Gravity.CENTER_HORIZONTAL
                })
                true
            }.getOrDefault(false)

            if (!webAdded) {
                container.addView(TextView(this).apply {
                    text = "Streaming virtual camera"
                    setTextColor(Color.WHITE)
                    setPadding(px(8), px(16), px(8), px(16))
                })
            }

            fun mutateEdit(fn: (JSONObject) -> Unit) {
                val cur = state.current ?: return
                val raw = state.editOf(cur.id)
                val obj = runCatching { if (raw.isNullOrBlank()) JSONObject() else JSONObject(raw) }.getOrDefault(JSONObject())
                fn(obj)
                state.setEdit(cur.id, obj.toString())
                pushPreview()
            }

            // Row 1: Transform controls (matching in-app browser floating preview)
            val row1 = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
                setPadding(0, px(4), 0, 0)
            }
            row1.addView(smallBtn("↺90", "#262C44") {
                mutateEdit { o -> o.put("rot", ((o.optInt("rot", 0) + 270) % 360)) }
            })
            row1.addView(smallBtn("↻90", "#262C44") {
                mutateEdit { o -> o.put("rot", ((o.optInt("rot", 0) + 90) % 360)) }
            })
            row1.addView(smallBtn("Flip⇆", "#262C44") {
                mutateEdit { o -> o.put("fx", !o.optBoolean("fx", false)) }
            })
            row1.addView(smallBtn("Flip⇅", "#262C44") {
                mutateEdit { o -> o.put("fy", !o.optBoolean("fy", false)) }
            })
            row1.addView(smallBtn("Reset", "#8060FF") {
                state.current?.let { state.setEdit(it.id, null); pushPreview() }
            })
            container.addView(row1)

            // Row 2: Bottom playback & hook control panel
            val row2 = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
                setPadding(0, px(2), 0, 0)
            }
            val toggleBtn = smallBtn(
                if (state.enabled) "Stop" else "Start",
                if (state.enabled) "#B3261E" else "#34D399"
            ) {}
            toggleBtn.setOnClickListener {
                state.turnCamera(!state.enabled)
                if (state.enabled) HookController.notifyMediaChanged(this) else MediaStreamService.stop(this)
                toggleBtn.text = if (state.enabled) "Stop" else "Start"
                (toggleBtn.background as? GradientDrawable)?.setColor(
                    Color.parseColor(if (state.enabled) "#B3261E" else "#34D399")
                )
            }
            val mirrorBtn = smallBtn("Mirror", if (state.mirror) "#8060FF" else "#262C44") {}
            mirrorBtn.setOnClickListener {
                state.changeMirror(!state.mirror)
                (mirrorBtn.background as? GradientDrawable)?.setColor(
                    Color.parseColor(if (state.mirror) "#8060FF" else "#262C44")
                )
                pushPreview()
            }

            row2.addView(smallBtn("Prev", "#262C44") { state.step(-1); pushPreview(); HookController.notifyMediaChanged(this) })
            row2.addView(smallBtn("Next", "#262C44") { state.step(1); pushPreview(); HookController.notifyMediaChanged(this) })
            row2.addView(mirrorBtn)
            row2.addView(toggleBtn)
            row2.addView(smallBtn("Unhook", "#B3261E") {
                HookController.unhook(this)
                stopSelf()
            })
            container.addView(row2)

            val lp = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                y = px(48)
            }

            var dX = 0f; var dY = 0f; var startX = 0; var startY = 0
            metaView.setOnTouchListener { _, ev ->
                when (ev.action) {
                    MotionEvent.ACTION_DOWN -> { startX = lp.x; startY = lp.y; dX = ev.rawX; dY = ev.rawY; true }
                    MotionEvent.ACTION_MOVE -> {
                        lp.x = startX + (ev.rawX - dX).toInt()
                        lp.y = startY + (ev.rawY - dY).toInt()
                        runCatching { wm.updateViewLayout(container, lp) }
                        true
                    }
                    else -> false
                }
            }

            wm.addView(container, lp)
            root = container
        }.onFailure {
            stopSelf()
        }
    }

    override fun onDestroy() {
        runCatching { previewWeb?.destroy() }
        previewWeb = null
        root?.let { r -> runCatching { wm.removeViewImmediate(r) } }
        root = null
        running = false
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun buildNotification(): Notification {
        val chId = "vcam_overlay"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java)
            if (nm?.getNotificationChannel(chId) == null) {
                nm?.createNotificationChannel(
                    NotificationChannel(chId, "Virtual Camera Overlay", NotificationManager.IMPORTANCE_LOW)
                )
            }
        }
        return NotificationCompat.Builder(this, chId)
            .setContentTitle("Watec VCamPro")
            .setContentText("Virtual camera overlay active for hooked app")
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .setOngoing(true)
            .build()
    }

    companion object {
        @Volatile var running = false
        fun start(ctx: Context) = runCatching {
            ContextCompat.startForegroundService(ctx, Intent(ctx, OverlayService::class.java))
        }

        fun stop(ctx: Context) = runCatching {
            ctx.stopService(Intent(ctx, OverlayService::class.java))
        }
    }
}

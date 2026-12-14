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

class OverlayService : Service() {
    private lateinit var wm: WindowManager
    private var root: LinearLayout? = null
    private var previewWeb: WebView? = null
    private val main = Handler(Looper.getMainLooper())

    @SuppressLint("SetJavaScriptEnabled", "ClickableViewAccessibility")
    override fun onCreate() {
        super.onCreate()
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

            val container = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(16, 12, 16, 12)
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#E611131A"))
                    cornerRadius = 28f
                    setStroke(2, Color.parseColor("#8060FF"))
                }
            }

            val dev = DeviceCatalog.byId(this, state.selectedDeviceId)
            val meta = MetadataBinder.resolve(this, dev)
            val metaView = TextView(this).apply {
                text = "${meta.badge} · ${meta.brand} ${meta.model}\n${meta.cam} · IP ${meta.ip}"
                setTextColor(if (meta.isSpoofed) Color.parseColor("#8AB4F8") else Color.LTGRAY)
                textSize = 11f
                setPadding(4, 0, 4, 8)
            }
            container.addView(metaView)

            val webAdded = runCatching {
                val web = WebView(this).apply {
                    setBackgroundColor(Color.BLACK)
                    settings.javaScriptEnabled = true
                    settings.mediaPlaybackRequiresUserGesture = false
                    settings.allowFileAccess = false
                    addJavascriptInterface(PreviewBridge(state, { b -> main.post { b() } }, {
                        state.current?.let { evaluateJavascript("preview.show(${state.itemJson(it)})", null) }
                    }), "VcamNative")
                    webViewClient = object : WebViewClient() {
                        override fun shouldInterceptRequest(view: WebView, req: WebResourceRequest): WebResourceResponse? =
                            if (req.url.host == "vcam.local") serveVcam(this@OverlayService, state, req, allowApp = true) else null
                    }
                    loadUrl("https://vcam.local/app/preview.html?compact=1")
                }
                previewWeb = web
                container.addView(web, LinearLayout.LayoutParams(420, 260).apply { gravity = Gravity.CENTER_HORIZONTAL })
                true
            }.getOrDefault(false)

            if (!webAdded) {
                container.addView(TextView(this).apply {
                    text = "Streaming virtual camera"
                    setTextColor(Color.WHITE)
                    setPadding(8, 20, 8, 20)
                })
            }

            val controls = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
                setPadding(0, 8, 0, 0)
            }

            fun ctrlBtn(label: String, bgHex: String, onClick: () -> Unit): Button = Button(this).apply {
                text = label
                textSize = 11f
                setTextColor(Color.WHITE)
                setPadding(12, 4, 12, 4)
                background = GradientDrawable().apply {
                    setColor(Color.parseColor(bgHex))
                    cornerRadius = 16f
                }
                setOnClickListener { onClick() }
            }

            val toggleBtn = ctrlBtn(if (state.enabled) "Stop" else "Start", if (state.enabled) "#B3261E" else "#34D399") {}
            toggleBtn.setOnClickListener {
                state.turnCamera(!state.enabled)
                toggleBtn.text = if (state.enabled) "Stop" else "Start"
            }

            controls.addView(ctrlBtn("Prev", "#262C44") {
                state.step(-1)
                state.current?.let { previewWeb?.evaluateJavascript("preview.show(${state.itemJson(it)})", null) }
            })
            controls.addView(ctrlBtn("Next", "#262C44") {
                state.step(1)
                state.current?.let { previewWeb?.evaluateJavascript("preview.show(${state.itemJson(it)})", null) }
            })
            controls.addView(ctrlBtn("Mirror", "#262C44") {
                state.changeMirror(!state.mirror)
                previewWeb?.evaluateJavascript("preview.options({mirror:${state.mirror},fit:'${if (state.fitCover) "cover" else "contain"}'})", null)
            })
            controls.addView(toggleBtn)
            controls.addView(ctrlBtn("Unhook", "#B3261E") {
                HookController.unhook(this)
            })
            container.addView(controls)

            val lp = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                y = 120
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
        root?.let { r -> runCatching { wm.removeView(r) } }
        root = null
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
        fun start(ctx: Context) = runCatching {
            ContextCompat.startForegroundService(ctx, Intent(ctx, OverlayService::class.java))
        }

        fun stop(ctx: Context) = runCatching {
            ctx.stopService(Intent(ctx, OverlayService::class.java))
        }
    }
}

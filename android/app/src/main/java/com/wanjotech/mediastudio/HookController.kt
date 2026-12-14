package com.wanjotech.mediastudio

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.provider.Settings
import java.util.concurrent.Executors

enum class CamMode { IDLE, LOCAL, STREAMING }

/**
 * Coordinates virtual camera availability without holding the phone's physical camera sensor,
 * preventing "camera is being used by another app" conflicts when a hooked app opens.
 */
class CameraArbiter(private val ctx: Context) {
    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private var attempt = 0

    fun acquire(onReady: () -> Unit, onFail: (Throwable) -> Unit) {
        io.execute {
            try {
                // Ensure any previous release settles before advertising virtual stream readiness
                if (attempt > 0) Thread.sleep(150L * attempt)
                VirtualCameraProvider.publishReady(true)
                attempt = 0
                main.post { onReady() }
            } catch (e: Exception) {
                if (attempt < 6) {
                    attempt++
                    VirtualCameraProvider.publishReady(false)
                    acquire(onReady, onFail)
                } else {
                    main.post { onFail(e) }
                }
            }
        }
    }

    fun release() {
        VirtualCameraProvider.publishReady(false)
        attempt = 0
    }
}

object ForegroundWatcher {
    private var pkg: String? = null
    private var handler: Handler? = null
    private var lastFg: Boolean? = null

    fun hasUsageAccess(ctx: Context): Boolean {
        val appOps = ctx.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
        @Suppress("DEPRECATION")
        val mode = appOps.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), ctx.packageName)
        return mode == AppOpsManager.MODE_ALLOWED
    }

    fun watch(ctx: Context, target: String, cb: (Boolean) -> Unit) {
        stop()
        pkg = target
        val appCtx = ctx.applicationContext
        val h = Handler(Looper.getMainLooper())
        handler = h
        val tick = object : Runnable {
            override fun run() {
                val t = pkg ?: return
                val cur = currentForeground(appCtx)
                // If usage access is not granted, treat hooked app as active once launched
                val fg = if (cur == null) true else (cur == t)
                if (lastFg != fg) {
                    lastFg = fg
                    cb(fg)
                }
                h.postDelayed(this, 450L)
            }
        }
        h.post(tick)
    }

    fun stop() {
        handler?.removeCallbacksAndMessages(null)
        handler = null
        pkg = null
        lastFg = null
    }

    private fun currentForeground(ctx: Context): String? {
        if (!hasUsageAccess(ctx)) return null
        val usm = ctx.getSystemService(UsageStatsManager::class.java) ?: return null
        val end = System.currentTimeMillis()
        val events = usm.queryEvents(end - 10_000, end) ?: return null
        var last: String? = null
        val ev = UsageEvents.Event()
        while (events.hasNextEvent()) {
            events.getNextEvent(ev)
            if (ev.eventType == UsageEvents.Event.ACTIVITY_RESUMED) last = ev.packageName
        }
        return last
    }
}

object HookController {
    @Volatile
    var mode: CamMode = CamMode.IDLE
        private set

    var activeState: VcamState? = null
    private var arbiter: CameraArbiter? = null
    private var onChangeListener: ((CamMode) -> Unit)? = null

    fun init(ctx: Context, state: VcamState, onChange: (CamMode) -> Unit) {
        activeState = state
        if (arbiter == null) arbiter = CameraArbiter(ctx.applicationContext)
        onChangeListener = onChange
        val saved = HookStore(ctx).hookedPackage
        if (!saved.isNullOrBlank()) {
            ForegroundWatcher.watch(ctx.applicationContext, saved) { foreground ->
                onForeground(ctx.applicationContext, foreground)
            }
        }
    }

    fun hook(ctx: Context, pkg: String, launchApp: Boolean = true) {
        val appCtx = ctx.applicationContext
        HookStore(appCtx).hookedPackage = pkg
        VirtualCameraProvider.publishReady(false)
        ForegroundWatcher.watch(appCtx, pkg) { foreground ->
            onForeground(appCtx, foreground)
        }
        if (Settings.canDrawOverlays(appCtx)) {
            onForeground(appCtx, true)
        }
        if (launchApp) {
            appCtx.packageManager.getLaunchIntentForPackage(pkg)?.let { intent ->
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                runCatching { appCtx.startActivity(intent) }
            }
        }
    }

    fun unhook(ctx: Context) {
        val appCtx = ctx.applicationContext
        HookStore(appCtx).hookedPackage = null
        ForegroundWatcher.stop()
        arbiter?.release()
        OverlayService.stop(appCtx)
        setMode(CamMode.IDLE)
    }

    private fun onForeground(ctx: Context, foreground: Boolean) {
        val arb = arbiter ?: CameraArbiter(ctx).also { arbiter = it }
        when {
            foreground && mode != CamMode.STREAMING -> {
                arb.acquire(
                    onReady = {
                        setMode(CamMode.STREAMING)
                        if (Settings.canDrawOverlays(ctx)) OverlayService.start(ctx)
                    },
                    onFail = { setMode(CamMode.IDLE) }
                )
            }
            !foreground && mode == CamMode.STREAMING -> {
                arb.release()
                OverlayService.stop(ctx)
                setMode(CamMode.IDLE)
            }
        }
    }

    fun localCameraNeeded(): Boolean = mode != CamMode.STREAMING

    private fun setMode(m: CamMode) {
        mode = m
        onChangeListener?.invoke(m)
    }
}

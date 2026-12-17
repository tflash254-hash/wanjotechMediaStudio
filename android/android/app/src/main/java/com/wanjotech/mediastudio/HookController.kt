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

object OverlayGate {
    private val home = mutableSetOf<String>()

    fun init(ctx: Context) {
        home.clear()
        val i = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        @Suppress("DEPRECATION")
        ctx.packageManager.queryIntentActivities(i, 0).forEach {
            it.activityInfo?.packageName?.let { p -> home += p }
        }
    }

    /** true only when the hooked app itself is the resumed activity (never launcher/home) */
    fun shouldShow(resumed: String?, hooked: String?): Boolean =
        resumed != null && resumed == hooked && resumed !in home
}

class CameraArbiter(private val ctx: Context) {
    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private var attempt = 0

    fun acquire(onReady: () -> Unit, onFail: (Throwable) -> Unit) {
        io.execute {
            try {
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
    private var handler: Handler? = null

    fun hasUsageAccess(ctx: Context): Boolean {
        val appOps = ctx.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
        @Suppress("DEPRECATION")
        val mode = appOps.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), ctx.packageName)
        return mode == AppOpsManager.MODE_ALLOWED
    }

    fun watch(ctx: Context) {
        stop()
        val appCtx = ctx.applicationContext
        val store = HookStore(appCtx)
        OverlayGate.init(appCtx)
        val h = Handler(Looper.getMainLooper())
        handler = h
        val tick = object : Runnable {
            override fun run() {
                val hooked = store.hookedPackage
                if (hooked == null) {
                    if (OverlayService.running) OverlayService.stop(appCtx)
                    return
                }
                val resumed = currentForeground(appCtx)
                val show = if (resumed == null) false else OverlayGate.shouldShow(resumed, hooked)
                if (show && !OverlayService.running && Settings.canDrawOverlays(appCtx)) {
                    OverlayService.start(appCtx)
                }
                if (!show && OverlayService.running) {
                    OverlayService.stop(appCtx)
                }
                h.postDelayed(this, 300L)
            }
        }
        h.post(tick)
    }

    fun stop() {
        handler?.removeCallbacksAndMessages(null)
        handler = null
    }

    fun currentForeground(ctx: Context): String? {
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
        OverlayGate.init(ctx.applicationContext)
        val saved = HookStore(ctx).hookedPackage
        VirtualCameraProvider.publishTarget(saved)
        if (!saved.isNullOrBlank()) {
            MediaStreamService.start(ctx.applicationContext)
            ForegroundWatcher.watch(ctx.applicationContext)
        }
    }

    fun hook(ctx: Context, pkg: String, launchApp: Boolean = true) {
        val appCtx = ctx.applicationContext
        HookStore(appCtx).hookedPackage = pkg
        // 1. Clear previous overlay state BEFORE launching target
        arbiter?.release()
        VirtualCameraProvider.publishReady(false)
        OverlayService.stop(appCtx)
        // 2. Publish target & start GL frame encoder service (no camera sensor touched)
        VirtualCameraProvider.publishTarget(pkg)
        VirtualCameraProvider.publishReady(true)
        MediaStreamService.start(appCtx)
        // 3. Watch foreground so overlay shows ONLY while hooked app is on screen
        ForegroundWatcher.watch(appCtx)
        // 4. Launch target app
        if (launchApp) {
            appCtx.packageManager.getLaunchIntentForPackage(pkg)?.let { intent ->
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                runCatching { appCtx.startActivity(intent) }
            }
        }
        setMode(CamMode.STREAMING)
    }

    fun notifyMediaChanged(ctx: Context) {
        if (mode == CamMode.STREAMING || !HookStore(ctx).hookedPackage.isNullOrBlank()) {
            MediaStreamService.refresh(ctx.applicationContext)
        }
    }

    fun unhook(ctx: Context) {
        val appCtx = ctx.applicationContext
        HookStore(appCtx).hookedPackage = null
        VirtualCameraProvider.publishTarget(null)
        ForegroundWatcher.stop()
        arbiter?.release()
        MediaStreamService.stop(appCtx)
        OverlayService.stop(appCtx)
        setMode(CamMode.IDLE)
    }

    fun localCameraNeeded(): Boolean = mode != CamMode.STREAMING

    private fun setMode(m: CamMode) {
        mode = m
        onChangeListener?.invoke(m)
    }
}

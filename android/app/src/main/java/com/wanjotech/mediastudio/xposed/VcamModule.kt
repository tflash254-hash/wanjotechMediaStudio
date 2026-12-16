package com.wanjotech.mediastudio.xposed

import android.app.AndroidAppHelper
import android.hardware.camera2.CameraCharacteristics
import android.media.MediaCodec
import android.media.MediaFormat
import android.net.LocalSocket
import android.net.LocalSocketAddress
import android.net.Uri
import android.os.Handler
import android.util.Log
import android.util.Range
import android.util.Size
import android.view.Surface
import de.robv.android.xposed.IXposedHookLoadPackage
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import de.robv.android.xposed.callbacks.XC_LoadPackage.LoadPackageParam
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.DataInputStream

object ModuleState {
    @Volatile var armed = false
    @Volatile var ourAppForeground = false
}

class VcamModule : IXposedHookLoadPackage {
    override fun handleLoadPackage(lp: LoadPackageParam) {
        if (lp.packageName == "com.wanjotech.mediastudio") return
        val target = readTargetFromProvider() ?: return
        if (lp.packageName != target) return
        ModuleState.armed = true
        Log.d("WatecVcam", "Module armed for ${lp.packageName}")
        hookCaptureSession(lp)
        hookCharacteristics(lp)
    }

    private fun readTargetFromProvider(): String? = runCatching {
        val ctx = AndroidAppHelper.currentApplication() ?: return null
        val uri = Uri.parse("content://com.wanjotech.mediastudio.vcam")
        ctx.contentResolver.call(uri, "target", null, null)?.getString("target")
    }.getOrNull()

    private fun hookCaptureSession(lp: LoadPackageParam) {
        runCatching {
            XposedHelpers.findAndHookMethod(
                "android.hardware.camera2.impl.CameraDeviceImpl",
                lp.classLoader,
                "createCaptureSession",
                List::class.java,
                "android.hardware.camera2.params.InputConfiguration",
                "android.hardware.camera2.CameraCaptureSession\$StateCallback",
                Handler::class.java,
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(p: MethodHookParam) {
                        if (!ModuleState.armed) return
                        Log.d("WatecVcam", "1. createCaptureSession hook fired")
                        @Suppress("UNCHECKED_CAST")
                        val surfaces = p.args[0] as? MutableList<Any> ?: return
                        val real = surfaces.filterIsInstance<Surface>().firstOrNull() ?: return
                        val virtual = VirtualSink.configure(real, 1280, 720) ?: return
                        surfaces.clear()
                        surfaces.add(virtual)
                    }
                }
            )
        }
    }

    private fun hookCharacteristics(lp: LoadPackageParam) {
        runCatching {
            val get = XposedHelpers.findMethodExact(
                "android.hardware.camera2.CameraCharacteristics",
                lp.classLoader,
                "get",
                CameraCharacteristics.Key::class.java
            )
            XposedBridge.hookMethod(get, object : XC_MethodHook() {
                override fun afterHookedMethod(p: MethodHookParam) {
                    if (!ModuleState.armed) return
                    val meta = ProfileCache.current() ?: return
                    val w = meta.optInt("pixelWidth", 4032)
                    val h = meta.optInt("pixelHeight", 3024)
                    val focal = meta.optDouble("focalMm", 4.3).toFloat()
                    val aperture = meta.optDouble("fNumber", 1.8).toFloat()
                    val isoMax = meta.optInt("isoMax", 3200)
                    val facing = if (meta.optString("facing") == "user") 0 else 1

                    when (p.args[0] as? CameraCharacteristics.Key<*>) {
                        CameraCharacteristics.SENSOR_INFO_PIXEL_ARRAY_SIZE -> p.result = Size(w, h)
                        CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS -> p.result = floatArrayOf(focal)
                        CameraCharacteristics.LENS_INFO_AVAILABLE_APERTURES -> p.result = floatArrayOf(aperture)
                        CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE -> p.result = Range(50, isoMax)
                        CameraCharacteristics.LENS_FACING -> p.result = facing
                    }
                }
            })
        }
    }
}

object ProfileCache {
    @Volatile private var cached: JSONObject? = null
    @Volatile private var lastAt = 0L

    fun current(): JSONObject? {
        val now = System.currentTimeMillis()
        if (cached != null && now - lastAt < 2000) return cached
        val jsonStr = runCatching {
            val ctx = AndroidAppHelper.currentApplication() ?: return null
            val uri = Uri.parse("content://com.wanjotech.mediastudio.vcam")
            ctx.contentResolver.call(uri, "meta", null, null)?.getString("json")
        }.getOrNull() ?: return cached
        return runCatching { JSONObject(jsonStr) }.getOrNull()?.also {
            cached = it
            lastAt = now
        }
    }
}

object VirtualSink {
    private var decoder: MediaCodec? = null

    fun configure(targetSurface: Surface, w: Int, h: Int): Surface? = runCatching {
        decoder?.let { runCatching { it.stop(); it.release() } }
        val d = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_VIDEO_AVC).apply {
            configure(MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, w, h), targetSurface, null, 0)
            start()
        }
        decoder = d
        SocketFeed.start(d)
        targetSurface
    }.getOrNull()
}

object SocketFeed {
    @Volatile private var worker: Thread? = null

    fun start(decoder: MediaCodec) {
        worker?.interrupt()
        worker = Thread {
            runCatching {
                val sock = LocalSocket()
                sock.connect(LocalSocketAddress("vcam_frames"))
                val inp = DataInputStream(BufferedInputStream(sock.inputStream))
                val info = MediaCodec.BufferInfo()
                var firstFrameLogged = false
                while (!Thread.currentThread().isInterrupted) {
                    val type = inp.readByte().toInt()
                    if (type == 1) { // TYPE_CONFIG
                        val len = inp.readInt()
                        val csd = ByteArray(len).also { inp.readFully(it) }
                        Log.d("WatecVcam", "2. TYPE_CONFIG csd-0 bytes=$len")
                        val idx = decoder.dequeueInputBuffer(10_000)
                        if (idx >= 0) {
                            decoder.getInputBuffer(idx)?.apply { clear(); put(csd) }
                            decoder.queueInputBuffer(idx, 0, len, 0L, MediaCodec.BUFFER_FLAG_CODEC_CONFIG)
                        }
                    } else if (type == 2) { // TYPE_FRAME
                        val flags = inp.readInt()
                        val pts = inp.readLong()
                        val len = inp.readInt()
                        val data = ByteArray(len).also { inp.readFully(it) }
                        if (!firstFrameLogged) {
                            Log.d("WatecVcam", "3. First TYPE_FRAME arrived bytes=$len")
                            firstFrameLogged = true
                        }
                        val idx = decoder.dequeueInputBuffer(10_000)
                        if (idx >= 0) {
                            decoder.getInputBuffer(idx)?.apply { clear(); put(data) }
                            decoder.queueInputBuffer(idx, 0, len, pts, flags)
                        }
                    }
                    var outIdx = decoder.dequeueOutputBuffer(info, 0)
                    while (outIdx >= 0) {
                        decoder.releaseOutputBuffer(outIdx, true)
                        Log.d("WatecVcam", "4. releaseOutputBuffer(true)")
                        outIdx = decoder.dequeueOutputBuffer(info, 0)
                    }
                }
            }
        }.also { it.start() }
    }
}

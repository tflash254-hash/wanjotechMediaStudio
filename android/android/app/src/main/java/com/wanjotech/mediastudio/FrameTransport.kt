package com.wanjotech.mediastudio

import android.graphics.Bitmap
import android.graphics.SurfaceTexture
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.net.LocalServerSocket
import android.net.LocalSocket
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.opengl.GLUtils
import android.util.Log
import android.view.Surface
import java.io.BufferedOutputStream
import java.io.DataOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

interface FrameSink {
    fun sendConfig(fmt: MediaFormat)
    fun sendFrame(bytes: ByteArray, flags: Int, pts: Long)
    fun close() {}
}

/**
 * Encodes loaded media (video via SurfaceTexture OES or still image via 2D Bitmap texture)
 * directly to H.264 on the GPU path. Never opens the physical camera sensor.
 */
class MediaGlEncoder(private val sink: FrameSink) {
    private var codec: MediaCodec? = null
    private var inputSurface: Surface? = null
    private var eglD: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var eglC: EGLContext = EGL14.EGL_NO_CONTEXT
    private var eglS: EGLSurface = EGL14.EGL_NO_SURFACE

    private var progOes = 0
    private var prog2d = 0
    private var texOes = 0
    private var tex2d = 0

    @Volatile private var st: SurfaceTexture? = null
    @Volatile private var decSurface: Surface? = null
    @Volatile private var pendingBitmap: Bitmap? = null
    @Volatile private var bitmapDirty = false
    @Volatile private var running = false
    private var texReady = CountDownLatch(1)

    private var glThread: Thread? = null
    private var drainer: Thread? = null

    private val quadCoords = floatArrayOf(
        -1f, -1f, 0f, 1f,
         1f, -1f, 1f, 1f,
        -1f,  1f, 0f, 0f,
         1f,  1f, 1f, 0f
    )
    private val quadBuf: FloatBuffer = ByteBuffer
        .allocateDirect(quadCoords.size * 4)
        .order(ByteOrder.nativeOrder())
        .asFloatBuffer()
        .apply { put(quadCoords); position(0) }

    fun start(width: Int, height: Int, fps: Int): Surface {
        stop()
        texReady = CountDownLatch(1)
        val w = (width / 2) * 2
        val h = (height / 2) * 2
        val c = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        val fmt = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, w, h).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, 4_000_000)
            setInteger(MediaFormat.KEY_FRAME_RATE, fps)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
        }
        c.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        val s = c.createInputSurface()
        c.start()
        codec = c
        inputSurface = s
        running = true
        drainer = Thread({ drain(c) }, "vcam-drain").also { it.start() }
        glThread = Thread({ loop(w, h, fps.coerceIn(10, 60)) }, "vcam-gl").also { it.start() }
        return s
    }

    /** Video source: waits for GL thread texture creation, then returns a Surface for MediaPlayer. */
    fun attachVideo(): Surface? {
        runCatching { texReady.await(2, TimeUnit.SECONDS) }
        if (texOes == 0) return null
        val t = SurfaceTexture(texOes)
        st = t
        return Surface(t).also { decSurface = it }
    }

    /** Still image source: uploaded as a GL_TEXTURE_2D and redrawn every frame. */
    fun attachImage(bmp: Bitmap) {
        st?.let { runCatching { it.release() } }
        st = null
        decSurface?.let { runCatching { it.release() } }
        decSurface = null
        pendingBitmap = bmp
        bitmapDirty = true
    }

    private fun loop(w: Int, h: Int, fps: Int) {
        val surf = inputSurface ?: return
        val frameDelayMs = (1000L / fps).coerceAtLeast(8L)
        try {
            initEgl(surf)
            GLES20.glViewport(0, 0, w, h)
            buildPrograms()
            texOes = createTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES)
            tex2d = createTexture(GLES20.GL_TEXTURE_2D)
            texReady.countDown()

            while (running) {
                GLES20.glClearColor(0f, 0f, 0f, 1f)
                GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
                val currentSt = st
                if (currentSt != null) {
                    runCatching { currentSt.updateTexImage() }
                    GLES20.glUseProgram(progOes)
                    GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
                    GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, texOes)
                    drawQuad(progOes)
                } else {
                    val bmp = pendingBitmap
                    if (bmp != null && !bmp.isRecycled) {
                        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex2d)
                        if (bitmapDirty) {
                            GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bmp, 0)
                            bitmapDirty = false
                        }
                        GLES20.glUseProgram(prog2d)
                        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
                        drawQuad(prog2d)
                    }
                }
                EGL14.eglSwapBuffers(eglD, eglS)
                Thread.sleep(frameDelayMs)
            }
        } catch (_: InterruptedException) {
            // graceful shutdown
        } catch (e: Exception) {
            Log.e("WatecVcam", "GL encoder loop error: ${e.message}", e)
        } finally {
            texReady.countDown()
            teardownGl()
        }
    }

    private fun drain(c: MediaCodec) {
        val info = MediaCodec.BufferInfo()
        var firstLogged = false
        while (running && !Thread.currentThread().isInterrupted) {
            val i = try {
                c.dequeueOutputBuffer(info, 10_000)
            } catch (_: Exception) {
                break
            }
            if (i == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                runCatching { sink.sendConfig(c.outputFormat) }
                continue
            }
            if (i < 0) continue
            val buf = c.getOutputBuffer(i)
            if (buf == null) {
                runCatching { c.releaseOutputBuffer(i, false) }
                continue
            }
            buf.position(info.offset)
            buf.limit(info.offset + info.size)
            val bytes = ByteArray(info.size).also { buf.get(it) }
            if (!firstLogged && info.size > 0 && (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                Log.d("WatecVcam", "encoder produced first frame bytes=${info.size}")
                firstLogged = true
            }
            runCatching { sink.sendFrame(bytes, info.flags, info.presentationTimeUs) }
            runCatching { c.releaseOutputBuffer(i, false) }
            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
        }
    }

    fun stop() {
        running = false
        glThread?.interrupt()
        runCatching { glThread?.join(500) }
        glThread = null
        drainer?.interrupt()
        drainer = null
        runCatching { codec?.stop() }
        runCatching { codec?.release() }
        codec = null
        runCatching { decSurface?.release() }
        decSurface = null
        runCatching { st?.release() }
        st = null
        runCatching { inputSurface?.release() }
        inputSurface = null
        pendingBitmap = null
        bitmapDirty = false
        sink.close()
    }

    private fun initEgl(surface: Surface) {
        eglD = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        val vers = IntArray(2)
        EGL14.eglInitialize(eglD, vers, 0, vers, 1)
        val cfg = arrayOfNulls<EGLConfig>(1)
        val numCfg = IntArray(1)
        EGL14.eglChooseConfig(
            eglD,
            intArrayOf(
                EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                EGL14.EGL_RED_SIZE, 8,
                EGL14.EGL_GREEN_SIZE, 8,
                EGL14.EGL_BLUE_SIZE, 8,
                EGL14.EGL_NONE
            ),
            0, cfg, 0, 1, numCfg, 0
        )
        eglC = EGL14.eglCreateContext(
            eglD, cfg[0], EGL14.EGL_NO_CONTEXT,
            intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0
        )
        eglS = EGL14.eglCreateWindowSurface(eglD, cfg[0], surface, intArrayOf(EGL14.EGL_NONE), 0)
        EGL14.eglMakeCurrent(eglD, eglS, eglS, eglC)
    }

    private fun buildPrograms() {
        val vs = """
            attribute vec2 aPos;
            attribute vec2 aTex;
            varying vec2 vTex;
            void main() {
                gl_Position = vec4(aPos, 0.0, 1.0);
                vTex = aTex;
            }
        """.trimIndent()
        val fsOes = """
            #extension GL_OES_EGL_image_external : require
            precision mediump float;
            uniform samplerExternalOES uTex;
            varying vec2 vTex;
            void main() {
                gl_FragColor = texture2D(uTex, vTex);
            }
        """.trimIndent()
        val fs2d = """
            precision mediump float;
            uniform sampler2D uTex;
            varying vec2 vTex;
            void main() {
                gl_FragColor = texture2D(uTex, vTex);
            }
        """.trimIndent()
        progOes = linkProgram(vs, fsOes)
        prog2d = linkProgram(vs, fs2d)
    }

    private fun linkProgram(vsSrc: String, fsSrc: String): Int {
        val vs = compileShader(GLES20.GL_VERTEX_SHADER, vsSrc)
        val fs = compileShader(GLES20.GL_FRAGMENT_SHADER, fsSrc)
        return GLES20.glCreateProgram().also { p ->
            GLES20.glAttachShader(p, vs)
            GLES20.glAttachShader(p, fs)
            GLES20.glLinkProgram(p)
        }
    }

    private fun compileShader(type: Int, src: String): Int =
        GLES20.glCreateShader(type).also { s ->
            GLES20.glShaderSource(s, src)
            GLES20.glCompileShader(s)
        }

    private fun createTexture(target: Int): Int {
        val ids = IntArray(1)
        GLES20.glGenTextures(1, ids, 0)
        GLES20.glBindTexture(target, ids[0])
        GLES20.glTexParameteri(target, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(target, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(target, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(target, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        return ids[0]
    }

    private fun drawQuad(program: Int) {
        val aPos = GLES20.glGetAttribLocation(program, "aPos")
        val aTex = GLES20.glGetAttribLocation(program, "aTex")
        val uTex = GLES20.glGetUniformLocation(program, "uTex")
        GLES20.glUniform1i(uTex, 0)
        quadBuf.position(0)
        GLES20.glVertexAttribPointer(aPos, 2, GLES20.GL_FLOAT, false, 16, quadBuf)
        GLES20.glEnableVertexAttribArray(aPos)
        quadBuf.position(2)
        GLES20.glVertexAttribPointer(aTex, 2, GLES20.GL_FLOAT, false, 16, quadBuf)
        GLES20.glEnableVertexAttribArray(aTex)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        GLES20.glDisableVertexAttribArray(aPos)
        GLES20.glDisableVertexAttribArray(aTex)
    }

    private fun teardownGl() {
        runCatching {
            if (texOes != 0) GLES20.glDeleteTextures(1, intArrayOf(texOes), 0)
            if (tex2d != 0) GLES20.glDeleteTextures(1, intArrayOf(tex2d), 0)
            if (progOes != 0) GLES20.glDeleteProgram(progOes)
            if (prog2d != 0) GLES20.glDeleteProgram(prog2d)
            if (eglD != EGL14.EGL_NO_DISPLAY) {
                EGL14.eglMakeCurrent(eglD, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
                if (eglS != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(eglD, eglS)
                if (eglC != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(eglD, eglC)
                EGL14.eglTerminate(eglD)
            }
        }
        eglD = EGL14.EGL_NO_DISPLAY
        eglC = EGL14.EGL_NO_CONTEXT
        eglS = EGL14.EGL_NO_SURFACE
        texOes = 0
        tex2d = 0
        progOes = 0
        prog2d = 0
    }
}

/**
 * Broadcasts H.264 TYPE_CONFIG + TYPE_FRAME packets to connected target processes.
 * Caches csd-0 so a target process connecting AFTER the encoder started immediately receives config.
 */
class SocketSink(private val server: LocalServerSocket) : FrameSink {
    private val clients = CopyOnWriteArrayList<DataOutputStream>()
    @Volatile private var cachedCsd0: ByteArray? = null
    @Volatile private var open = true

    private val acceptThread = Thread({
        while (open && !Thread.currentThread().isInterrupted) {
            val sock: LocalSocket = try {
                server.accept()
            } catch (_: Exception) {
                break
            }
            runCatching {
                val out = DataOutputStream(BufferedOutputStream(sock.outputStream))
                cachedCsd0?.let { csd ->
                    synchronized(out) {
                        out.writeByte(TYPE_CONFIG)
                        out.writeInt(csd.size)
                        out.write(csd)
                        out.flush()
                    }
                    Log.d("WatecVcam", "replayed csd-0 bytes=${csd.size} to new client")
                }
                clients.add(out)
            }
        }
    }, "vcam-accept").also { it.start() }

    override fun sendConfig(fmt: MediaFormat) {
        val csd0 = fmt.getByteBuffer("csd-0")
        if (csd0 == null) {
            Log.w("WatecVcam", "sendConfig missing csd-0")
            return
        }
        val b = ByteArray(csd0.remaining()).also { csd0.duplicate().get(it) }
        cachedCsd0 = b
        Log.d("WatecVcam", "csd-0 emitted bytes=${b.size}")
        broadcast { out ->
            out.writeByte(TYPE_CONFIG)
            out.writeInt(b.size)
            out.write(b)
            out.flush()
        }
    }

    override fun sendFrame(bytes: ByteArray, flags: Int, pts: Long) {
        if (clients.isEmpty()) return
        broadcast { out ->
            out.writeByte(TYPE_FRAME)
            out.writeInt(flags)
            out.writeLong(pts)
            out.writeInt(bytes.size)
            out.write(bytes)
            out.flush()
        }
    }

    private inline fun broadcast(write: (DataOutputStream) -> Unit) {
        for (out in clients) {
            try {
                synchronized(out) { write(out) }
            } catch (_: Exception) {
                clients.remove(out)
                runCatching { out.close() }
            }
        }
    }

    override fun close() {
        open = false
        acceptThread.interrupt()
        for (out in clients) runCatching { out.close() }
        clients.clear()
        runCatching { server.close() }
    }

    companion object {
        const val TYPE_CONFIG = 1
        const val TYPE_FRAME = 2
    }
}

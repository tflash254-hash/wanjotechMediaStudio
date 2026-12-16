package com.wanjotech.mediastudio

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.net.LocalServerSocket
import android.util.Log
import android.view.Surface
import java.io.BufferedOutputStream
import java.io.DataOutputStream

interface FrameSink {
    fun sendConfig(fmt: MediaFormat)
    fun sendFrame(bytes: ByteArray, flags: Int, pts: Long)
}

class StreamEncoder(private val sink: FrameSink) {
    private var codec: MediaCodec? = null
    private var surface: Surface? = null
    private var drainer: Thread? = null

    fun start(width: Int, height: Int, fps: Int): Surface {
        val c = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        val fmt = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, 4_000_000)
            setInteger(MediaFormat.KEY_FRAME_RATE, fps)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
        }
        c.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        val s = c.createInputSurface()
        c.start()
        codec = c
        surface = s
        drainer = Thread { drain(c) }.also { it.start() }
        return s
    }

    private fun drain(c: MediaCodec) {
        val info = MediaCodec.BufferInfo()
        while (!Thread.currentThread().isInterrupted) {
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
                c.releaseOutputBuffer(i, false)
                continue
            }
            buf.position(info.offset)
            buf.limit(info.offset + info.size)
            val bytes = ByteArray(info.size).also { buf.get(it) }
            runCatching { sink.sendFrame(bytes, info.flags, info.presentationTimeUs) }
            c.releaseOutputBuffer(i, false)
            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
        }
    }

    fun stop() {
        drainer?.interrupt()
        drainer = null
        runCatching { codec?.stop() }
        runCatching { codec?.release() }
        codec = null
        runCatching { surface?.release() }
        surface = null
    }
}

class SocketSink(private val server: LocalServerSocket) : FrameSink {
    private var out: DataOutputStream? = null

    override fun sendConfig(fmt: MediaFormat) {
        out = server.accept()?.outputStream?.let { DataOutputStream(BufferedOutputStream(it)) }
        val csd0 = fmt.getByteBuffer("csd-0")
        if (csd0 == null) {
            Log.w("WatecVcam", "sendConfig missing csd-0")
            return
        }
        val b = ByteArray(csd0.remaining()).also { csd0.get(it) }
        Log.d("WatecVcam", "sendConfig produced csd-0 bytes=${b.size}")
        out?.apply {
            writeByte(TYPE_CONFIG)
            writeInt(b.size)
            write(b)
            flush()
        }
    }

    override fun sendFrame(bytes: ByteArray, flags: Int, pts: Long) {
        val o = out ?: return
        o.writeByte(TYPE_FRAME)
        o.writeInt(flags)
        o.writeLong(pts)
        o.writeInt(bytes.size)
        o.write(bytes)
        o.flush()
    }

    companion object {
        const val TYPE_CONFIG = 1
        const val TYPE_FRAME = 2
    }
}

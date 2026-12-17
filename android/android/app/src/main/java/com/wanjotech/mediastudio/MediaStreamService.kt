package com.wanjotech.mediastudio

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.BitmapFactory
import android.media.MediaPlayer
import android.net.LocalServerSocket
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.os.ParcelFileDescriptor
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat

/**
 * Feeds the active loaded media (video or still image) into a GPU H.264 encoder served over
 * LocalServerSocket("vcam_frames"). Never opens the physical camera sensor, so the in-app
 * WebView browser and hooked external apps stream simultaneously without contention.
 */
class MediaStreamService : Service() {
    private var server: LocalServerSocket? = null
    private var encoder: MediaGlEncoder? = null
    private var player: MediaPlayer? = null
    private var videoPfd: ParcelFileDescriptor? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForegroundSafe()
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        startOrRefreshStream()
        return START_STICKY
    }

    private fun startOrRefreshStream() {
        stopMedia()
        val state = HookController.activeState ?: VcamState(this).also { HookController.activeState = it }
        val item = state.current
        if (item == null) {
            Log.w("WatecVcam", "MediaStreamService: no active media selected")
            return
        }

        val dev = DeviceCatalog.byId(this, state.selectedDeviceId)
        val cam = dev?.cameras?.firstOrNull { it.facing == "back" } ?: dev?.cameras?.firstOrNull()
        val w = (cam?.width ?: 1280).coerceIn(640, 1920)
        val h = (cam?.height ?: 720).coerceIn(480, 1080)
        val fps = (cam?.fps ?: 30).coerceIn(15, 60)

        if (encoder == null) {
            val srv = runCatching { LocalServerSocket(SOCKET_NAME) }.getOrElse {
                Log.e("WatecVcam", "LocalServerSocket($SOCKET_NAME) failed: ${it.message}")
                return
            }
            server = srv
            encoder = MediaGlEncoder(SocketSink(srv)).also { it.start(w, h, fps) }
        }
        val enc = encoder ?: return
        val uri = Uri.parse(item.uri)

        if (item.type == "video") {
            val surf = enc.attachVideo() ?: return
            runCatching {
                val pfd = contentResolver.openFileDescriptor(uri, "r") ?: return
                videoPfd = pfd
                player = MediaPlayer().apply {
                    setDataSource(pfd.fileDescriptor)
                    isLooping = state.loop
                    setVolume(0f, 0f)
                    setSurface(surf)
                    setOnPreparedListener { it.start() }
                    prepareAsync()
                }
            }.onFailure {
                Log.e("WatecVcam", "MediaPlayer failed for $uri: ${it.message}")
            }
        } else {
            runCatching {
                contentResolver.openInputStream(uri)?.use { ins ->
                    BitmapFactory.decodeStream(ins)?.let { bmp ->
                        enc.attachImage(bmp)
                    }
                }
            }.onFailure {
                Log.e("WatecVcam", "Bitmap decode failed for $uri: ${it.message}")
            }
        }
    }

    private fun stopMedia() {
        runCatching { player?.stop() }
        runCatching { player?.release() }
        player = null
        runCatching { videoPfd?.close() }
        videoPfd = null
    }

    private fun startForegroundSafe() {
        val notif = buildNotification()
        runCatching {
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(3, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            } else {
                startForeground(3, notif)
            }
        }.onFailure {
            runCatching { startForeground(3, notif) }
        }
    }

    private fun buildNotification(): Notification {
        val chId = "vcam_stream"
        if (Build.VERSION.SDK_INT >= 26) {
            val nm = getSystemService(NotificationManager::class.java)
            nm?.createNotificationChannel(
                NotificationChannel(chId, "Virtual Camera Stream", NotificationManager.IMPORTANCE_LOW)
            )
        }
        return NotificationCompat.Builder(this, chId)
            .setContentTitle("Watec VCamPro")
            .setContentText("Streaming virtual camera frames")
            .setSmallIcon(R.mipmap.ic_launcher)
            .setOngoing(true)
            .build()
    }

    override fun onDestroy() {
        stopMedia()
        encoder?.stop()
        encoder = null
        runCatching { server?.close() }
        server = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val SOCKET_NAME = "vcam_frames"
        private const val ACTION_REFRESH = "com.wanjotech.mediastudio.ACTION_STREAM_REFRESH"
        private const val ACTION_STOP = "com.wanjotech.mediastudio.ACTION_STREAM_STOP"

        fun start(ctx: Context) {
            val intent = Intent(ctx, MediaStreamService::class.java)
            runCatching { ContextCompat.startForegroundService(ctx, intent) }
        }

        fun refresh(ctx: Context) {
            val intent = Intent(ctx, MediaStreamService::class.java).setAction(ACTION_REFRESH)
            runCatching { ContextCompat.startForegroundService(ctx, intent) }
        }

        fun stop(ctx: Context) {
            runCatching { ctx.stopService(Intent(ctx, MediaStreamService::class.java)) }
        }
    }
}

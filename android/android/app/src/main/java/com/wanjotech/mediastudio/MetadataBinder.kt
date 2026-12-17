package com.wanjotech.mediastudio

import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.os.Build

data class MetaRows(
    val badge: String,
    val brand: String,
    val model: String,
    val cam: String,
    val ip: String,
    val isSpoofed: Boolean
)

object MetadataBinder {
    fun resolve(ctx: Context, profile: DeviceProfile?): MetaRows {
        return if (profile != null) fromProfile(profile) else fromSensor(ctx)
    }

    private fun fromProfile(p: DeviceProfile): MetaRows {
        val c = p.cameras.firstOrNull { it.facing == "back" } ?: p.cameras.first()
        return MetaRows(
            badge = p.label,
            brand = p.brand,
            model = p.model,
            cam = "${c.width}x${c.height} · ${c.fps}fps · f/${c.aperture} · ${c.focalLength}mm · ISO≤${c.isoMax}",
            ip = p.identity.ip,
            isSpoofed = true
        )
    }

    private fun fromSensor(ctx: Context): MetaRows {
        val spec = runCatching {
            val cm = ctx.getSystemService(CameraManager::class.java)
            val id = cm?.cameraIdList?.firstOrNull()
            if (cm != null && id != null) {
                val ch = cm.getCameraCharacteristics(id)
                val size = ch.get(CameraCharacteristics.SENSOR_INFO_PIXEL_ARRAY_SIZE)
                val focal = ch.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.firstOrNull()
                val res = if (size != null) "${size.width}x${size.height}" else "Camera"
                val fl = if (focal != null) " · ${"%.1f".format(focal)}mm" else ""
                res + fl
            } else "device camera"
        }.getOrDefault("device camera")

        return MetaRows(
            badge = "device camera",
            brand = Build.BRAND,
            model = Build.MODEL,
            cam = spec,
            ip = NetworkIdentity.localIp(),
            isSpoofed = false
        )
    }
}

package com.wanjotech.mediastudio

import android.content.Context
import com.wanjotech.mediastudio.camera.CameraProfile
import com.wanjotech.mediastudio.camera.CameraProfileStore
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest

data class Identity(
    val ip: String,
    val user: String? = null,
    val pass: String? = null,
    val tz: String = "UTC",
    val locale: String = "en-US",
    val screen: String = "1080x2400",
    val webgl: String = "Adreno (TM) 750"
)

data class CameraSpec(
    val facing: String,
    val width: Int,
    val height: Int,
    val fps: Int,
    val focalLength: Float,
    val aperture: Float,
    val isoMax: Int
)

data class DeviceProfile(
    val id: String,
    val label: String,
    val userAgent: String,
    val brand: String,
    val model: String,
    val identity: Identity,
    val cameras: List<CameraSpec>
) {
    fun toCameraProfile(base: CameraProfile): CameraProfile {
        val cam = cameras.firstOrNull { it.facing == "back" } ?: cameras.firstOrNull()
        val w = cam?.width ?: base.pixelWidth
        val h = cam?.height ?: base.pixelHeight
        val facing = if (cam?.facing == "front") "user" else "environment"
        val devId = sha256("$brand|$model|$id|$w" + "x" + "$h")
        val grpId = sha256("$brand|$model|$id")
        return CameraProfile.Builder().apply {
            val cls = this::class.java
            fun set(name: String, value: Any) {
                runCatching {
                    val field = cls.getDeclaredField(name)
                    field.isAccessible = true
                    field.set(this@apply, value)
                }
            }
            set("facing", facing)
            set("cameraId", "0")
            set("label", "camera2 0, facing " + if (facing == "user") "front" else "back")
            set("deviceId", devId)
            set("groupId", grpId)
            set("pixelWidth", w)
            set("pixelHeight", h)
            set("orientation", base.orientation)
            set("hardwareLevel", base.hardwareLevel)
            set("sensorWidthMm", base.sensorWidthMm)
            set("sensorHeightMm", base.sensorHeightMm)
            set("focalMm", cam?.focalLength ?: base.focalMm)
            set("focal35mm", base.focal35mm)
            set("fNumber", cam?.aperture ?: base.fNumber)
            set("isoMin", base.isoMin)
            set("isoMax", cam?.isoMax ?: base.isoMax)
            set("exposureMinNs", base.exposureMinNs)
            set("exposureMaxNs", base.exposureMaxNs)
            set("maxDigitalZoom", base.maxDigitalZoom)
            set("fpsMax", (cam?.fps ?: base.fpsMax.toInt()).toFloat())
            set("flash", base.flash)
            set("make", brand.replaceFirstChar { it.uppercase() })
            set("manufacturer", brand)
            set("model", model)
            set("device", id)
            set("androidRelease", base.androidRelease)
            set("sdkInt", base.sdkInt)
        }.build()
    }

    private fun sha256(input: String): String = try {
        MessageDigest.getInstance("SHA-256")
            .digest(input.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
    } catch (_: Exception) {
        input
    }
}

object DeviceCatalog {
    @Volatile
    private var cached: List<DeviceProfile>? = null

    fun load(ctx: Context): List<DeviceProfile> {
        cached?.let { return it }
        val list = runCatching {
            val text = ctx.assets.open("device_profiles.json").bufferedReader().use { it.readText() }
            val arr = JSONArray(text)
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                val camsArr = o.optJSONArray("cameras") ?: JSONArray()
                val cams = (0 until camsArr.length()).map { j ->
                    val c = camsArr.getJSONObject(j)
                    CameraSpec(
                        facing = c.optString("facing", "back"),
                        width = c.optInt("width", 4032),
                        height = c.optInt("height", 3024),
                        fps = c.optInt("fps", 30),
                        focalLength = c.optDouble("focalLength", 4.3).toFloat(),
                        aperture = c.optDouble("aperture", 1.8).toFloat(),
                        isoMax = c.optInt("isoMax", 3200)
                    )
                }
                val idObj = o.optJSONObject("identity")
                val identity = Identity(
                    ip = idObj?.optString("ip", "10.42.100.1") ?: "10.42.100.1",
                    user = idObj?.optString("user", "")?.ifBlank { null },
                    pass = idObj?.optString("pass", "")?.ifBlank { null },
                    tz = idObj?.optString("tz", "UTC") ?: "UTC",
                    locale = idObj?.optString("locale", "en-US") ?: "en-US",
                    screen = idObj?.optString("screen", "1080x2400") ?: "1080x2400",
                    webgl = idObj?.optString("webgl", "Adreno (TM) 750") ?: "Adreno (TM) 750"
                )
                DeviceProfile(
                    id = o.getString("id"),
                    label = o.getString("label"),
                    userAgent = o.getString("userAgent"),
                    brand = o.optString("brand", "Android"),
                    model = o.optString("model", "Device"),
                    identity = identity,
                    cameras = cams
                )
            }
        }.getOrDefault(emptyList())
        cached = list
        return list
    }

    fun byId(ctx: Context, id: String?): DeviceProfile? =
        if (id.isNullOrBlank()) null else load(ctx).firstOrNull { it.id == id }

    fun activeCameraProfile(ctx: Context, selectedDeviceId: String?): CameraProfile {
        val base = CameraProfileStore.get(ctx)
        val dev = byId(ctx, selectedDeviceId) ?: return base
        return dev.toCameraProfile(base)
    }

    fun activeProfileJson(ctx: Context, selectedDeviceId: String?): String = try {
        val base = CameraProfileStore.get(ctx)
        val dev = byId(ctx, selectedDeviceId)
        val camProf = dev?.toCameraProfile(base) ?: base
        val obj: JSONObject = camProf.toJson()
        if (dev != null) {
            obj.put("brand", dev.brand)
            obj.put("ip", dev.identity.ip)
            obj.put("tz", dev.identity.tz)
            obj.put("locale", dev.identity.locale)
            obj.put("screen", dev.identity.screen)
            obj.put("webgl", dev.identity.webgl)
        }
        obj.toString()
    } catch (_: Exception) {
        "{}"
    }
}

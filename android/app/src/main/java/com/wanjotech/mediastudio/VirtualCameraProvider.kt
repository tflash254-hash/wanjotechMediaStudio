package com.wanjotech.mediastudio

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.Bundle

class VirtualCameraProvider : ContentProvider() {
    override fun onCreate(): Boolean = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
        val b = Bundle()
        val ctx = context
        when (method) {
            "id" -> b.putString("id", if (ready) VIRTUAL_ID else null)
            "meta" -> if (ctx != null) {
                val prefs = ctx.getSharedPreferences("vcam", android.content.Context.MODE_PRIVATE)
                val devId = prefs.getString("selectedDeviceId", null)
                b.putString("json", DeviceCatalog.activeProfileJson(ctx, devId))
            }
        }
        return b
    }

    override fun query(u: Uri, p: Array<out String>?, s: String?, sa: Array<out String>?, so: String?): Cursor? = null
    override fun getType(u: Uri): String? = null
    override fun insert(u: Uri, v: ContentValues?): Uri? = null
    override fun delete(u: Uri, s: String?, sa: Array<out String>?): Int = 0
    override fun update(u: Uri, v: ContentValues?, s: String?, sa: Array<out String>?): Int = 0

    companion object {
        const val VIRTUAL_ID = "vcam0"
        @Volatile var ready = false
        fun publishReady(v: Boolean) { ready = v }
    }
}

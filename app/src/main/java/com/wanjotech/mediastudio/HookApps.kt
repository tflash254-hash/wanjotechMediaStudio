package com.wanjotech.mediastudio

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class HookableApp(val pkg: String, val label: String, val icon: Drawable)

class AppRepository(private val ctx: Context) {
    suspend fun cameraApps(): List<HookableApp> = withContext(Dispatchers.IO) {
        val pm = ctx.packageManager
        @Suppress("DEPRECATION")
        pm.getInstalledPackages(PackageManager.GET_PERMISSIONS)
            .asSequence()
            .filter { it.packageName != ctx.packageName }
            .filter { it.requestedPermissions?.contains(Manifest.permission.CAMERA) == true }
            .filter { pm.getLaunchIntentForPackage(it.packageName) != null }
            .mapNotNull { pi ->
                val ai = pi.applicationInfo ?: return@mapNotNull null
                HookableApp(
                    pkg = pi.packageName,
                    label = ai.loadLabel(pm).toString(),
                    icon = ai.loadIcon(pm)
                )
            }
            .sortedBy { it.label.lowercase() }
            .toList()
    }
}

class HookStore(ctx: Context) {
    private val prefs = ctx.applicationContext.getSharedPreferences("hooks", Context.MODE_PRIVATE)
    var hookedPackage: String?
        get() = prefs.getString("hooked", null)
        set(v) { prefs.edit().putString("hooked", v).apply() }
}

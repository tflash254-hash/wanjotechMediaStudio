package com.wanjotech.mediastudio

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.browser.customtabs.CustomTabsCallback
import androidx.browser.customtabs.CustomTabsClient
import androidx.browser.customtabs.CustomTabsIntent
import androidx.browser.customtabs.CustomTabsServiceConnection
import androidx.browser.customtabs.CustomTabsSession

object ChromeBridge {
    private var client: CustomTabsClient? = null
    private var session: CustomTabsSession? = null

    private val connection = object : CustomTabsServiceConnection() {
        override fun onCustomTabsServiceConnected(name: ComponentName, c: CustomTabsClient) {
            client = c
            runCatching { c.warmup(0L) }
            session = c.newSession(object : CustomTabsCallback() {})
        }

        override fun onServiceDisconnected(name: ComponentName) {
            client = null
            session = null
        }
    }

    private fun provider(ctx: Context): String? =
        runCatching { CustomTabsClient.getPackageName(ctx, null, false) }.getOrNull()

    fun warm(ctx: Context) {
        val pkg = provider(ctx) ?: return
        runCatching { CustomTabsClient.bindCustomTabsService(ctx.applicationContext, pkg, connection) }
    }

    fun open(ctx: Context, uri: Uri) {
        val pkg = provider(ctx)
        if (pkg != null) {
            val intent = CustomTabsIntent.Builder(session)
                .setShowTitle(true)
                .setUrlBarHidingEnabled(true)
                .setShareState(CustomTabsIntent.SHARE_STATE_ON)
                .build()
            intent.intent.setPackage(pkg)
            runCatching { session?.mayLaunchUrl(uri, null, null) }
            runCatching { intent.launchUrl(ctx, uri); return }
        }
        runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, uri)) }
            .onFailure {
                runCatching {
                    ctx.startActivity(
                        Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=com.android.chrome"))
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                }
            }
    }
}

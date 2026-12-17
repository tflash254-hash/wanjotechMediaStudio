package com.wanjotech.mediastudio

import androidx.webkit.ProxyConfig
import androidx.webkit.ProxyController
import androidx.webkit.WebViewFeature
import java.net.Inet4Address
import java.net.NetworkInterface
import java.util.concurrent.Executors

object NetworkIdentity {
    private val io = Executors.newSingleThreadExecutor()

    fun apply(p: DeviceProfile) {
        // Apply WebView proxy override only when a proxy port/auth is explicitly configured.
        if (p.identity.ip.contains(":") && WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE)) {
            runCatching {
                val cfg = ProxyConfig.Builder().addProxyRule(p.identity.ip).build()
                ProxyController.getInstance().setProxyOverride(cfg, io) {}
            }
        } else {
            clear()
        }
    }

    fun clear() {
        if (WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE)) {
            runCatching { ProxyController.getInstance().clearProxyOverride(io) {} }
        }
    }

    fun localIp(): String = runCatching {
        NetworkInterface.getNetworkInterfaces().toList()
            .flatMap { it.inetAddresses.toList() }
            .firstOrNull { !it.isLoopbackAddress && it is Inet4Address }
            ?.hostAddress ?: "—"
    }.getOrDefault("—")
}

package com.peppedess.neptunelink

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.net.InetAddress
import kotlin.coroutines.resume

/** Indirizzo salvato della stampante. */
object Prefs {
    private fun sp(c: Context) = c.getSharedPreferences("neptune", Context.MODE_PRIVATE)
    fun host(c: Context): String? = sp(c).getString("host", null)
    fun setHost(c: Context, h: String?) = sp(c).edit().putString("host", h).apply()
    fun lastState(c: Context): String = sp(c).getString("last_state", "offline")!!
    fun setLastState(c: Context, s: String) = sp(c).edit().putString("last_state", s).apply()
    fun lastFile(c: Context): String = sp(c).getString("last_file", "")!!
    fun setLastFile(c: Context, s: String) = sp(c).edit().putString("last_file", s).apply()
}

object Discovery {

    /** Cerca la XIAO in rete (mDNS "_neptunelink._tcp", poi neptune.local). Ritorna "http://ip" o null. */
    suspend fun find(ctx: Context, timeoutMs: Long = 6000): String? {
        nsd(ctx, timeoutMs)?.let { return it }
        return withContext(Dispatchers.IO) {
            runCatching { InetAddress.getByName("neptune.local").hostAddress }.getOrNull()
                ?.let { "http://$it" }
                ?.takeIf { runCatching { NeptuneApi(it).status() }.isSuccess }
        }
    }

    @Suppress("DEPRECATION")
    private suspend fun nsd(ctx: Context, timeoutMs: Long): String? {
        val nsd = ctx.getSystemService(Context.NSD_SERVICE) as NsdManager
        val wifi = ctx.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        val lock = wifi.createMulticastLock("neptune").apply { setReferenceCounted(false); acquire() }
        var active: NsdManager.DiscoveryListener? = null
        try {
            return withTimeoutOrNull(timeoutMs) {
                suspendCancellableCoroutine<String?> { cont ->
                    var done = false
                    val listener = object : NsdManager.DiscoveryListener {
                        override fun onDiscoveryStarted(t: String) {}
                        override fun onDiscoveryStopped(t: String) {}
                        override fun onStartDiscoveryFailed(t: String, e: Int) { if (!done) { done = true; cont.resume(null) } }
                        override fun onStopDiscoveryFailed(t: String, e: Int) {}
                        override fun onServiceLost(s: NsdServiceInfo) {}
                        override fun onServiceFound(s: NsdServiceInfo) {
                            nsd.resolveService(s, object : NsdManager.ResolveListener {
                                override fun onResolveFailed(si: NsdServiceInfo, e: Int) {}
                                override fun onServiceResolved(si: NsdServiceInfo) {
                                    val ip = si.host?.hostAddress ?: return
                                    if (!done) {
                                        done = true
                                        val port = if (si.port == 80 || si.port == 0) "" else ":${si.port}"
                                        cont.resume("http://$ip$port")
                                    }
                                }
                            })
                        }
                    }
                    active = listener
                    nsd.discoverServices("_neptunelink._tcp", NsdManager.PROTOCOL_DNS_SD, listener)
                }
            }
        } finally {
            active?.let { l -> runCatching { nsd.stopServiceDiscovery(l) } }
            runCatching { lock.release() }
        }
    }
}

package com.peppedess.neptunelink

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiNetworkSpecifier
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.FormBody
import okhttp3.Request
import java.io.IOException
import kotlin.coroutines.resume

/**
 * Configura il Wi-Fi di una XIAO nuova: il telefono si collega da solo alla rete "NeptuneLink",
 * invia nome e password della rete di casa e la XIAO si riavvia collegata.
 */
object Provisioner {
    const val AP_SSID = "NeptuneLink"
    const val AP_PASS = "neptune3pro"

    suspend fun provision(ctx: Context, homeSsid: String, homePass: String, onStep: (String) -> Unit) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            throw IOException("Su questo Android collegati a mano alla rete $AP_SSID e apri http://192.168.4.1")
        }
        val cm = ctx.getSystemService(ConnectivityManager::class.java)
        onStep("Collegamento a $AP_SSID…")
        val spec = WifiNetworkSpecifier.Builder().setSsid(AP_SSID).setWpa2Passphrase(AP_PASS).build()
        val request = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .setNetworkSpecifier(spec)
            .build()

        var callback: ConnectivityManager.NetworkCallback? = null
        try {
            val network: Network = withTimeout(60_000) {
                suspendCancellableCoroutine<Network> { cont ->
                    val cb = object : ConnectivityManager.NetworkCallback() {
                        override fun onAvailable(n: Network) { if (cont.isActive) cont.resume(n) }
                        override fun onUnavailable() { if (cont.isActive) cont.cancel(IOException("Rete $AP_SSID non trovata: la XIAO è accesa?")) }
                    }
                    callback = cb
                    cm.requestNetwork(request, cb)
                }
            }
            onStep("Invio della rete di casa…")
            withContext(Dispatchers.IO) {
                val c = NeptuneApi.client.newBuilder().socketFactory(network.socketFactory).build()
                val body = FormBody.Builder().add("s", homeSsid).add("p", homePass).build()
                var last: Exception? = null
                repeat(3) {
                    try {
                        c.newCall(Request.Builder().url("http://192.168.4.1/wifi").post(body).build()).execute().use { r ->
                            if (r.code < 400) return@withContext
                            last = IOException("HTTP ${r.code}")
                        }
                    } catch (e: Exception) {
                        last = e
                        Thread.sleep(1500)
                    }
                }
                throw IOException("La XIAO non risponde: ${last?.message}")
            }
            onStep("Fatto! La XIAO si riavvia sulla rete di casa…")
        } finally {
            callback?.let { runCatching { cm.unregisterNetworkCallback(it) } }
        }
    }
}

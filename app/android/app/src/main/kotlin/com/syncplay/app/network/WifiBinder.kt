package com.syncplay.app.network

import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.os.Build
import okhttp3.OkHttpClient
import java.net.Inet4Address
import java.net.NetworkInterface

data class NetworkSnapshot(
    val transportLabel: String,
    val localIp: String?,
    val wifiNoInternet: Boolean,
    val staApSupported: Boolean,
    val wifiDirectSupported: Boolean
)

/**
 * Binds process traffic and sockets directly to the active local Wi-Fi network
 * via ConnectivityManager.bindProcessToNetwork() so cellular data and Android's
 * "no internet" checks do not interfere with offline SyncPlay sessions.
 */
class WifiBinder(private val context: Context) {
    private val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    private val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager

    @Suppress("DEPRECATION")
    fun findWifiNetwork(): Network? {
        for (net in cm.allNetworks) {
            val caps = cm.getNetworkCapabilities(net) ?: continue
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) return net
        }
        return null
    }

    fun bindToWifiNetwork(): Boolean {
        val net = findWifiNetwork() ?: return false
        return runCatching { cm.bindProcessToNetwork(net) }.getOrDefault(false)
    }

    fun unbindProcessNetwork() {
        runCatching { cm.bindProcessToNetwork(null) }
    }

    fun buildBoundOkHttpClient(): OkHttpClient {
        val net = findWifiNetwork()
        val b = OkHttpClient.Builder()
        if (net != null) b.socketFactory(net.socketFactory)
        return b.build()
    }

    fun getLocalIpAddress(): String? {
        val candidates = mutableListOf<Pair<Int, String>>()
        val interfaces = runCatching { NetworkInterface.getNetworkInterfaces()?.toList() }.getOrNull()
            ?: emptyList()
        for (intf in interfaces) {
            if (!intf.isUp || intf.isLoopback) continue
            val name = intf.name.lowercase()
            val prio = when {
                name.startsWith("wlan") || name.startsWith("ap") || name.startsWith("swlan") -> 0
                name.startsWith("p2p") -> 1
                else -> 2
            }
            for (addr in intf.inetAddresses) {
                if (addr is Inet4Address && !addr.isLoopbackAddress) {
                    val host = addr.hostAddress ?: continue
                    if (host.startsWith("192.168.") || host.startsWith("10.") || host.startsWith("172.")) {
                        candidates.add(prio to host)
                    }
                }
            }
        }
        return candidates.minByOrNull { it.first }?.second
    }

    fun isStaApConcurrencySupported(): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching { wm.isStaApConcurrencySupported }.getOrDefault(false)
        } else false

    fun isWifiDirectSupported(): Boolean =
        context.packageManager.hasSystemFeature(PackageManager.FEATURE_WIFI_DIRECT)

    fun inspect(): NetworkSnapshot {
        val net = findWifiNetwork()
        val caps = net?.let { cm.getNetworkCapabilities(it) }
        val hasWifi = caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
        val hasInternet = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
        val ip = getLocalIpAddress()
        val label = when {
            hasWifi -> "Wi-Fi"
            ip != null -> "Hotspot"
            else -> "Offline"
        }
        return NetworkSnapshot(
            transportLabel = label,
            localIp = ip,
            wifiNoInternet = hasWifi && !hasInternet,
            staApSupported = isStaApConcurrencySupported(),
            wifiDirectSupported = isWifiDirectSupported()
        )
    }
}

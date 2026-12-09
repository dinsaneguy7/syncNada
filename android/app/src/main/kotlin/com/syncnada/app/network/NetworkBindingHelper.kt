package com.syncnada.app.network

import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.os.Build
import com.syncnada.app.audio.RelayHardwareCapability
import okhttp3.OkHttpClient
import java.net.Inet4Address
import java.net.NetworkInterface
import javax.net.SocketFactory

data class LocalNetworkStatus(
    val activeTransport: String, // Wi-Fi, Hotspot/Tether, Ethernet, None
    val localIpAddress: String?,
    val hasInternet: Boolean,
    val wifiNoInternetWarning: Boolean,
    val staApConcurrencySupported: Boolean,
    val wifiDirectSupported: Boolean,
    val capabilitySummary: String
)

/**
 * Inspects active local networks via ConnectivityManager, binds OkHttp/sockets to the local Wi-Fi
 * network (preventing Android from routing local LAN traffic over cellular when hotspot has no internet),
 * and accurately detects hardware STA/AP concurrency for Relay mode.
 */
class NetworkBindingHelper(private val context: Context) : RelayHardwareCapability {

    private val connectivityManager =
        context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    private val wifiManager =
        context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager

    fun findBestLocalNetwork(): Network? {
        val networks = connectivityManager.allNetworks
        var wifiNetwork: Network? = null
        for (net in networks) {
            val caps = connectivityManager.getNetworkCapabilities(net) ?: continue
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
                wifiNetwork = net
                break
            }
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) && wifiNetwork == null) {
                wifiNetwork = net
            }
        }
        return wifiNetwork
    }

    fun buildBoundOkHttpClient(): OkHttpClient {
        val net = findBestLocalNetwork()
        val builder = OkHttpClient.Builder()
        if (net != null) {
            builder.socketFactory(net.socketFactory)
        }
        return builder.build()
    }

    fun getSocketFactory(): SocketFactory =
        findBestLocalNetwork()?.socketFactory ?: SocketFactory.getDefault()

    fun getLocalIpAddress(): String? {
        val candidates = mutableListOf<Pair<Int, String>>()
        val interfaces = runCatching { NetworkInterface.getNetworkInterfaces()?.toList() }.getOrNull() ?: emptyList()
        for (intf in interfaces) {
            if (!intf.isUp || intf.isLoopback) continue
            val name = intf.name.lowercase()
            val priority = when {
                name.startsWith("wlan") || name.startsWith("ap") || name.startsWith("swlan") -> 0
                name.startsWith("p2p") -> 1
                name.startsWith("eth") -> 2
                else -> 3
            }
            for (addr in intf.inetAddresses) {
                if (addr is Inet4Address && !addr.isLoopbackAddress) {
                    val host = addr.hostAddress ?: continue
                    if (host.startsWith("192.168.") || host.startsWith("10.") || host.startsWith("172.")) {
                        candidates.add(priority to host)
                    }
                }
            }
        }
        return candidates.minByOrNull { it.first }?.second
    }

    fun inspectStatus(): LocalNetworkStatus {
        val net = findBestLocalNetwork()
        val caps = net?.let { connectivityManager.getNetworkCapabilities(it) }
        val hasWifi = caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
        val hasInternet = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
        val ip = getLocalIpAddress()

        val transport = when {
            hasWifi -> "Wi-Fi"
            ip != null -> "Hotspot / Local Interface"
            else -> "Disconnected"
        }

        val staAp = isSimultaneousStaApSupported()
        val wifiDirect = isWifiDirectSupported()
        return LocalNetworkStatus(
            activeTransport = transport,
            localIpAddress = ip,
            hasInternet = hasInternet,
            wifiNoInternetWarning = (hasWifi && !hasInternet),
            staApConcurrencySupported = staAp,
            wifiDirectSupported = wifiDirect,
            capabilitySummary = capabilityReason()
        )
    }

    override fun isSimultaneousStaApSupported(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching { wifiManager.isStaApConcurrencySupported }.getOrDefault(false)
        } else {
            false
        }
    }

    override fun isWifiDirectSupported(): Boolean =
        context.packageManager.hasSystemFeature(PackageManager.FEATURE_WIFI_DIRECT)

    override fun capabilityReason(): String {
        val staAp = isSimultaneousStaApSupported()
        val p2p = isWifiDirectSupported()
        return when {
            staAp -> "Hardware supports simultaneous Wi-Fi Client + Hotspot (STA/AP concurrency)."
            p2p -> "STA/AP concurrency unavailable on this device/OS; LAN Relay over shared Wi-Fi supported."
            else -> "Hardware does not advertise STA/AP concurrency or Wi-Fi Direct; Relay restricted to same-LAN forwarding."
        }
    }
}

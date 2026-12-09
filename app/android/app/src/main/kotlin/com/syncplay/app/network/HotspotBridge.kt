package com.syncplay.app.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiManager
import android.net.wifi.WifiNetworkSpecifier
import android.os.Build

data class RelayHotspotCredentials(
    val ssid: String,
    val passphrase: String
)

/**
 * Capability-checked bridge for invisible layered hotspot relays.
 * Only activates relay hotspot mode when WifiManager.isStaApConcurrencySupported() is true.
 */
class HotspotBridge(private val context: Context) {
    private val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
    private val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager

    private var reservation: WifiManager.LocalOnlyHotspotReservation? = null
    private var relayCallback: ConnectivityManager.NetworkCallback? = null

    fun canActAsRelay(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching { wm.isStaApConcurrencySupported }.getOrDefault(false)
        } else false
    }

    @Suppress("DEPRECATION")
    fun startRelayHotspot(onReady: (RelayHotspotCredentials?) -> Unit) {
        if (!canActAsRelay()) {
            onReady(null)
            return
        }
        runCatching {
            wm.startLocalOnlyHotspot(object : WifiManager.LocalOnlyHotspotCallback() {
                override fun onStarted(res: WifiManager.LocalOnlyHotspotReservation) {
                    reservation = res
                    val creds = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        val cfg = res.softApConfiguration
                        val ssid = cfg.ssid ?: ""
                        val pass = cfg.passphrase ?: ""
                        if (ssid.isNotEmpty()) RelayHotspotCredentials(ssid, pass) else null
                    } else {
                        val cfg = res.wifiConfiguration
                        val ssid = cfg?.SSID ?: ""
                        val pass = cfg?.preSharedKey ?: ""
                        if (ssid.isNotEmpty()) RelayHotspotCredentials(ssid, pass) else null
                    }
                    onReady(creds)
                }

                override fun onFailed(reason: Int) {
                    onReady(null)
                }
            }, null)
        }.onFailure { onReady(null) }
    }

    fun joinRelayHotspot(
        ssid: String,
        passphrase: String,
        onConnected: (Boolean) -> Unit
    ) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            onConnected(false)
            return
        }
        val specifier = WifiNetworkSpecifier.Builder()
            .setSsid(ssid)
            .apply { if (passphrase.isNotEmpty()) setWpa2Passphrase(passphrase) }
            .build()
        val request = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .setNetworkSpecifier(specifier)
            .build()

        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                runCatching { cm.bindProcessToNetwork(network) }
                onConnected(true)
            }

            override fun onUnavailable() {
                onConnected(false)
            }
        }
        relayCallback = cb
        runCatching { cm.requestNetwork(request, cb) }.onFailure { onConnected(false) }
    }

    fun stopAll() {
        runCatching { reservation?.close() }
        reservation = null
        relayCallback?.let { runCatching { cm.unregisterNetworkCallback(it) } }
        relayCallback = null
    }
}

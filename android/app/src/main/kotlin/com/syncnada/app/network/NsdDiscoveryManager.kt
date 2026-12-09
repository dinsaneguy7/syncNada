package com.syncnada.app.network

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.nio.charset.StandardCharsets

data class DiscoveredSession(
    val serviceName: String,
    val sessionName: String,
    val hostIp: String,
    val wsPort: Int,
    val httpPort: Int,
    val mode: String,
    val hostDeviceName: String
)

/**
 * Local offline session discovery via Android NsdManager (_syncnada._tcp.).
 */
class NsdDiscoveryManager(context: Context) {

    companion object {
        const val SERVICE_TYPE = "_syncnada._tcp."
    }

    private val nsdManager = context.getSystemService(Context.NSD_SERVICE) as NsdManager
    private var registrationListener: NsdManager.RegistrationListener? = null
    private var discoveryListener: NsdManager.DiscoveryListener? = null

    private val _discovered = MutableStateFlow<List<DiscoveredSession>>(emptyList())
    val discoveredSessions: StateFlow<List<DiscoveredSession>> = _discovered.asStateFlow()

    fun registerSession(
        sessionId: String,
        sessionName: String,
        wsPort: Int,
        httpPort: Int,
        mode: String,
        hostDeviceName: String
    ) {
        unregisterSession()
        val serviceInfo = NsdServiceInfo().apply {
            serviceName = "SyncNada-${sessionId.take(6)}"
            serviceType = SERVICE_TYPE
            port = wsPort
            setAttribute("sname", sessionName.take(32))
            setAttribute("http", httpPort.toString())
            setAttribute("mode", mode)
            setAttribute("host", hostDeviceName.take(24))
        }

        val listener = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(info: NsdServiceInfo) {}
            override fun onRegistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {}
            override fun onServiceUnregistered(arg0: NsdServiceInfo) {}
            override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {}
        }
        registrationListener = listener
        runCatching {
            nsdManager.registerService(serviceInfo, NsdManager.PROTOCOL_DNS_SD, listener)
        }
    }

    fun unregisterSession() {
        registrationListener?.let { listener ->
            runCatching { nsdManager.unregisterService(listener) }
        }
        registrationListener = null
    }

    fun startDiscovery() {
        stopDiscovery()
        _discovered.value = emptyList()

        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(regType: String) {}

            override fun onServiceFound(service: NsdServiceInfo) {
                if (!service.serviceType.contains("_syncnada")) return
                resolveService(service)
            }

            override fun onServiceLost(service: NsdServiceInfo) {
                _discovered.value = _discovered.value.filterNot { it.serviceName == service.serviceName }
            }

            override fun onDiscoveryStopped(serviceType: String) {}
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                runCatching { nsdManager.stopServiceDiscovery(this) }
            }

            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {}
        }
        discoveryListener = listener
        runCatching {
            nsdManager.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener)
        }
    }

    fun stopDiscovery() {
        discoveryListener?.let { listener ->
            runCatching { nsdManager.stopServiceDiscovery(listener) }
        }
        discoveryListener = null
    }

    @Suppress("DEPRECATION")
    private fun resolveService(service: NsdServiceInfo) {
        runCatching {
            nsdManager.resolveService(service, object : NsdManager.ResolveListener {
                override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {}

                override fun onServiceResolved(info: NsdServiceInfo) {
                    val hostAddr = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                        info.hostAddresses.firstOrNull()?.hostAddress ?: info.host?.hostAddress
                    } else {
                        info.host?.hostAddress
                    } ?: return

                    val attrs = info.attributes ?: emptyMap()
                    fun attr(k: String, fallback: String): String =
                        attrs[k]?.let { String(it, StandardCharsets.UTF_8) } ?: fallback

                    val item = DiscoveredSession(
                        serviceName = info.serviceName,
                        sessionName = attr("sname", info.serviceName),
                        hostIp = hostAddr,
                        wsPort = info.port,
                        httpPort = attr("http", (info.port + 1).toString()).toIntOrNull() ?: (info.port + 1),
                        mode = attr("mode", "PARTY"),
                        hostDeviceName = attr("host", "Host")
                    )
                    val updated = _discovered.value.filterNot { it.serviceName == item.serviceName } + item
                    _discovered.value = updated
                }
            })
        }
    }
}

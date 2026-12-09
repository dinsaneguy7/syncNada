package com.syncplay.app.network

import android.content.Context
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailability
import com.google.android.gms.nearby.Nearby
import com.google.android.gms.nearby.connection.AdvertisingOptions
import com.google.android.gms.nearby.connection.ConnectionInfo
import com.google.android.gms.nearby.connection.ConnectionLifecycleCallback
import com.google.android.gms.nearby.connection.ConnectionResolution
import com.google.android.gms.nearby.connection.ConnectionsClient
import com.google.android.gms.nearby.connection.DiscoveredEndpointInfo
import com.google.android.gms.nearby.connection.DiscoveryOptions
import com.google.android.gms.nearby.connection.EndpointDiscoveryCallback
import com.google.android.gms.nearby.connection.Payload
import com.google.android.gms.nearby.connection.PayloadCallback
import com.google.android.gms.nearby.connection.PayloadTransferUpdate
import com.google.android.gms.nearby.connection.Strategy
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject
import java.nio.charset.StandardCharsets

data class NearbyEndpointSession(
    val endpointId: String,
    val endpointName: String,
    val sessionName: String,
    val hotspotSsid: String?,
    val hotspotPassphrase: String?,
    val hostIp: String?,
    val wsPort: Int
)

/**
 * Google Nearby Connections bridge for discovery, small groups, and relay hotspot
 * credential advertisement. Gracefully degrades if Play Services or permissions are unavailable.
 */
class NearbyBridge(private val context: Context) {
    companion object {
        const val SERVICE_ID = "com.syncplay.app"
    }

    private val client: ConnectionsClient? by lazy {
        val status = runCatching {
            GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(context)
        }.getOrDefault(ConnectionResult.SERVICE_MISSING)
        if (status == ConnectionResult.SUCCESS) Nearby.getConnectionsClient(context) else null
    }

    private val _discovered = MutableStateFlow<List<NearbyEndpointSession>>(emptyList())
    val discovered: StateFlow<List<NearbyEndpointSession>> = _discovered.asStateFlow()

    var onPayloadReceived: ((endpointId: String, json: JSONObject) -> Unit)? = null

    fun isAvailable(): Boolean = client != null

    fun startAdvertising(advertiseLabel: String) {
        val c = client ?: return
        runCatching {
            c.startAdvertising(
                advertiseLabel,
                SERVICE_ID,
                lifecycleCallback,
                AdvertisingOptions.Builder().setStrategy(Strategy.P2P_CLUSTER).build()
            )
        }
    }

    fun startDiscovery() {
        val c = client ?: return
        _discovered.value = emptyList()
        runCatching {
            c.startDiscovery(
                SERVICE_ID,
                discoveryCallback,
                DiscoveryOptions.Builder().setStrategy(Strategy.P2P_CLUSTER).build()
            )
        }
    }

    fun connectToEndpoint(endpointId: String, localName: String) {
        val c = client ?: return
        runCatching {
            c.requestConnection(localName, endpointId, lifecycleCallback)
        }
    }

    fun sendJson(endpointId: String, json: JSONObject) {
        val c = client ?: return
        val bytes = json.toString().toByteArray(StandardCharsets.UTF_8)
        runCatching { c.sendPayload(endpointId, Payload.fromBytes(bytes)) }
    }

    fun stopAll() {
        val c = client ?: return
        runCatching {
            c.stopAdvertising()
            c.stopDiscovery()
            c.stopAllEndpoints()
        }
    }

    private val payloadCallback = object : PayloadCallback() {
        override fun onPayloadReceived(endpointId: String, payload: Payload) {
            val bytes = payload.asBytes() ?: return
            val json = runCatching { JSONObject(String(bytes, StandardCharsets.UTF_8)) }.getOrNull() ?: return
            onPayloadReceived?.invoke(endpointId, json)
        }

        override fun onPayloadTransferUpdate(endpointId: String, update: PayloadTransferUpdate) {}
    }

    private val lifecycleCallback = object : ConnectionLifecycleCallback() {
        override fun onConnectionInitiated(endpointId: String, info: ConnectionInfo) {
            client?.acceptConnection(endpointId, payloadCallback)
        }

        override fun onConnectionResult(endpointId: String, result: ConnectionResolution) {}

        override fun onDisconnected(endpointId: String) {
            _discovered.value = _discovered.value.filterNot { it.endpointId == endpointId }
        }
    }

    private val discoveryCallback = object : EndpointDiscoveryCallback() {
        override fun onEndpointFound(endpointId: String, info: DiscoveredEndpointInfo) {
            val raw = info.endpointName
            val parsed = runCatching { JSONObject(raw) }.getOrNull()
            val entry = NearbyEndpointSession(
                endpointId = endpointId,
                endpointName = raw,
                sessionName = parsed?.optString("sessionName", raw) ?: raw,
                hotspotSsid = parsed?.optString("ssid", "")?.takeIf { it.isNotEmpty() },
                hotspotPassphrase = parsed?.optString("pass", "")?.takeIf { it.isNotEmpty() },
                hostIp = parsed?.optString("ip", "")?.takeIf { it.isNotEmpty() },
                wsPort = parsed?.optInt("port", 8765) ?: 8765
            )
            _discovered.value = _discovered.value.filterNot { it.endpointId == endpointId } + entry
        }

        override fun onEndpointLost(endpointId: String) {
            _discovered.value = _discovered.value.filterNot { it.endpointId == endpointId }
        }
    }
}

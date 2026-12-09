package com.syncnada.app.network

import com.syncnada.app.audio.ClockProvider
import com.syncnada.app.audio.SystemClockProvider
import org.java_websocket.WebSocket
import org.java_websocket.handshake.ClientHandshake
import org.java_websocket.server.WebSocketServer
import org.json.JSONObject
import java.net.InetSocketAddress
import java.util.concurrent.ConcurrentHashMap

/**
 * Low-latency WebSocket server used by both the Primary Coordinator and Relay Nodes.
 * Fast-paths SYNC_PING replies with t2/t3 timestamps immediately on arrival to minimize jitter.
 */
class SessionWebSocketServer(
    port: Int,
    private val clockProvider: ClockProvider = SystemClockProvider(),
    private val clockTimeProvider: () -> Long = { clockProvider.elapsedRealtimeNanos() },
    private val onClientMessage: (deviceId: String?, socket: WebSocket, json: JSONObject) -> Unit,
    private val onClientDisconnected: (deviceId: String?) -> Unit
) : WebSocketServer(InetSocketAddress(port)) {

    private val deviceSockets = ConcurrentHashMap<String, WebSocket>()
    private val socketToDevice = ConcurrentHashMap<WebSocket, String>()

    init {
        isReuseAddr = true
        connectionLostTimeout = 10
    }

    fun registerAuthenticatedDevice(deviceId: String, socket: WebSocket) {
        deviceSockets[deviceId] = socket
        socketToDevice[socket] = deviceId
    }

    fun getConnectedDeviceIds(): Set<String> = deviceSockets.keys.toSet()

    fun sendToDevice(deviceId: String, json: JSONObject): Boolean {
        val sock = deviceSockets[deviceId] ?: return false
        if (!sock.isOpen) return false
        runCatching { sock.send(json.toString()) }
        return true
    }

    fun broadcastJson(json: JSONObject, excludeDeviceId: String? = null) {
        val payload = json.toString()
        for ((devId, sock) in deviceSockets) {
            if (devId != excludeDeviceId && sock.isOpen) {
                runCatching { sock.send(payload) }
            }
        }
    }

    fun kickDevice(deviceId: String) {
        val sock = deviceSockets.remove(deviceId)
        if (sock != null) {
            socketToDevice.remove(sock)
            runCatching { sock.close(4003, "Removed by host") }
        }
    }

    override fun onOpen(conn: WebSocket, handshake: ClientHandshake?) {}

    override fun onClose(conn: WebSocket, code: Int, reason: String?, remote: Boolean) {
        val devId = socketToDevice.remove(conn)
        if (devId != null) {
            deviceSockets.remove(devId, conn)
        }
        onClientDisconnected(devId)
    }

    override fun onMessage(conn: WebSocket, message: String) {
        val t2 = clockTimeProvider()
        val json = runCatching { JSONObject(message) }.getOrNull() ?: return
        val type = json.optString("type")

        if (type == "SYNC_PING") {
            val t3 = clockTimeProvider()
            val pong = JSONObject().apply {
                put("type", "SYNC_PONG")
                put("seq", json.optInt("seq", 0))
                put("t1", json.optLong("t1", 0L))
                put("t2", t2)
                put("t3", t3)
            }
            runCatching { conn.send(pong.toString()) }
            return
        }

        val devId = socketToDevice[conn]
        onClientMessage(devId, conn, json)
    }

    override fun onError(conn: WebSocket?, ex: Exception?) {}

    override fun onStart() {}
}

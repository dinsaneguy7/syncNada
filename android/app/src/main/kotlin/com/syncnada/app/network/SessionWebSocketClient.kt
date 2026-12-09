package com.syncnada.app.network

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Resilient WebSocket client bound to the active local Wi-Fi network with exponential backoff
 * reconnection and relay-failover endpoint switching.
 */
class SessionWebSocketClient(
    private val httpClientProvider: () -> OkHttpClient,
    private val onConnected: () -> Unit,
    private val onMessageJson: (JSONObject) -> Unit,
    private val onDisconnected: (String?) -> Unit
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var currentUrl: String? = null

    @Volatile
    private var shouldStayConnected: Boolean = false

    @Volatile
    private var activeSocket: WebSocket? = null

    private var reconnectJob: Job? = null
    private var backoffMs: Long = 500L

    fun connect(wsUrl: String) {
        currentUrl = wsUrl
        shouldStayConnected = true
        backoffMs = 500L
        openSocket(wsUrl)
    }

    fun switchEndpoint(newWsUrl: String) {
        currentUrl = newWsUrl
        backoffMs = 500L
        reconnectJob?.cancel()
        runCatching { activeSocket?.close(1000, "Switching relay parent") }
        activeSocket = null
        if (shouldStayConnected) {
            openSocket(newWsUrl)
        }
    }

    fun sendJson(json: JSONObject): Boolean {
        val ws = activeSocket ?: return false
        return ws.send(json.toString())
    }

    fun disconnect() {
        shouldStayConnected = false
        reconnectJob?.cancel()
        reconnectJob = null
        runCatching { activeSocket?.close(1000, "Client disconnected") }
        activeSocket = null
    }

    private fun openSocket(url: String) {
        runCatching { activeSocket?.cancel() }
        val client = httpClientProvider().newBuilder()
            .pingInterval(8, TimeUnit.SECONDS)
            .connectTimeout(5, TimeUnit.SECONDS)
            .build()

        val request = Request.Builder().url(url).build()
        activeSocket = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                backoffMs = 500L
                onConnected()
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                val json = runCatching { JSONObject(text) }.getOrNull() ?: return
                onMessageJson(json)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                if (activeSocket === webSocket) activeSocket = null
                onDisconnected(reason)
                if (shouldStayConnected && code != 4003) {
                    scheduleReconnect()
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (activeSocket === webSocket) activeSocket = null
                onDisconnected(t.message)
                if (shouldStayConnected) {
                    scheduleReconnect()
                }
            }
        })
    }

    private fun scheduleReconnect() {
        if (reconnectJob?.isActive == true) return
        val url = currentUrl ?: return
        reconnectJob = scope.launch {
            delay(backoffMs)
            backoffMs = (backoffMs * 2L).coerceAtMost(10_000L)
            if (isActive && shouldStayConnected) {
                openSocket(url)
            }
        }
    }
}

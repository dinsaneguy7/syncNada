package com.syncnada.app

import com.syncnada.app.network.SessionWebSocketServer
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class WebSocketServerTest {

    @Test
    fun pureKotlinWebSocketHandshakeAndSyncPingPongWorkWithOkHttp() {
        val pongLatch = CountDownLatch(1)
        val authLatch = CountDownLatch(1)
        var pongJson: JSONObject? = null
        var authAckJson: JSONObject? = null

        val server = SessionWebSocketServer(
            port = 0,
            clockTimeProvider = { 9_000_000_000L },
            onClientMessage = { _, conn, json ->
                if (json.optString("type") == "AUTH_JOIN") {
                    conn.send(JSONObject().put("type", "AUTH_OK").put("pin", "123456").toString())
                }
            },
            onClientDisconnected = {}
        )
        server.start()
        val port = server.boundPort
        assertTrue(port > 0)

        val client = OkHttpClient()
        val req = Request.Builder().url("ws://127.0.0.1:$port").build()
        val ws = client.newWebSocket(req, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                webSocket.send(JSONObject().put("type", "SYNC_PING").put("seq", 7).put("t1", 1000L).toString())
                webSocket.send(JSONObject().put("type", "AUTH_JOIN").put("deviceId", "d1").toString())
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                val j = JSONObject(text)
                when (j.optString("type")) {
                    "SYNC_PONG" -> {
                        pongJson = j
                        pongLatch.countDown()
                    }
                    "AUTH_OK" -> {
                        authAckJson = j
                        authLatch.countDown()
                    }
                }
            }
        })

        try {
            assertTrue("Timed out waiting for SYNC_PONG", pongLatch.await(5, TimeUnit.SECONDS))
            assertTrue("Timed out waiting for AUTH_OK", authLatch.await(5, TimeUnit.SECONDS))
            assertNotNull(pongJson)
            assertEquals(7, pongJson!!.getInt("seq"))
            assertEquals(9_000_000_000L, pongJson!!.getLong("t2"))
            assertNotNull(authAckJson)
            assertEquals("123456", authAckJson!!.getString("pin"))
        } finally {
            ws.close(1000, "Done")
            server.stop()
            client.dispatcher.executorService.shutdown()
        }
    }
}

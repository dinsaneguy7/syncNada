package com.syncplay.app

import com.syncplay.app.network.LanWsServer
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

class LanTransportTest {

    @Test
    fun lanWebSocketHandlesNtpPingPongAndHelloStateLoopback() {
        val pongLatch = CountDownLatch(1)
        val stateLatch = CountDownLatch(1)
        var pongJson: JSONObject? = null
        var stateJson: JSONObject? = null

        val server = LanWsServer(
            port = 0,
            clockNowNanos = { 5_000_000_000L },
            onMessage = { _, conn, json ->
                if (json.optString("type") == "hello") {
                    conn.send(
                        JSONObject().apply {
                            put("v", 1)
                            put("type", "state")
                            put("sessionId", "s1")
                            put("epoch", 1)
                            put("seq", 1)
                            put("senderId", "host")
                            put("hostTimeNanos", 5_000_000_000L)
                            put("payload", JSONObject().put("ok", true))
                        }.toString()
                    )
                }
            },
            onDisconnected = {}
        )
        val port = server.start()
        assertTrue(port > 0)

        val client = OkHttpClient()
        val ws = client.newWebSocket(
            Request.Builder().url("ws://127.0.0.1:$port").build(),
            object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    webSocket.send(
                        JSONObject().apply {
                            put("v", 1)
                            put("type", "ping")
                            put("sessionId", "s1")
                            put("seq", 3)
                            put("payload", JSONObject().put("t1", 1234L))
                        }.toString()
                    )
                    webSocket.send(
                        JSONObject().apply {
                            put("v", 1)
                            put("type", "hello")
                            put("sessionId", "s1")
                            put("senderId", "guest")
                        }.toString()
                    )
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    val j = JSONObject(text)
                    when (j.optString("type")) {
                        "pong" -> {
                            pongJson = j
                            pongLatch.countDown()
                        }
                        "state" -> {
                            stateJson = j
                            stateLatch.countDown()
                        }
                    }
                }
            }
        )

        try {
            assertTrue(pongLatch.await(5, TimeUnit.SECONDS))
            assertTrue(stateLatch.await(5, TimeUnit.SECONDS))
            assertNotNull(pongJson)
            assertEquals(1234L, pongJson!!.getJSONObject("payload").getLong("t1"))
            assertEquals(5_000_000_000L, pongJson!!.getJSONObject("payload").getLong("t2"))
            assertNotNull(stateJson)
            assertTrue(stateJson!!.getJSONObject("payload").getBoolean("ok"))
        } finally {
            ws.close(1000, "Done")
            server.stop()
            client.dispatcher.executorService.shutdown()
        }
    }
}

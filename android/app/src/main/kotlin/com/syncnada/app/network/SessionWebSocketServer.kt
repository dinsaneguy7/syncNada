package com.syncnada.app.network

import com.syncnada.app.audio.ClockProvider
import com.syncnada.app.audio.SystemClockProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.InputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap

/**
 * Pure-Kotlin RFC 6455 WebSocket server built on ServerSocket with zero external library dependencies.
 * Fast-paths SYNC_PING replies with t2/t3 timestamps immediately on arrival to minimize jitter.
 */
class SessionWebSocketServer(
    private val port: Int,
    private val clockProvider: ClockProvider = SystemClockProvider(),
    private val clockTimeProvider: () -> Long = { clockProvider.elapsedRealtimeNanos() },
    private val onClientMessage: (deviceId: String?, socket: ClientConnection, json: JSONObject) -> Unit,
    private val onClientDisconnected: (deviceId: String?) -> Unit
) {
    class ClientConnection(private val socket: Socket) {
        private val input = BufferedInputStream(socket.getInputStream())
        private val output = BufferedOutputStream(socket.getOutputStream())
        private val writeLock = Any()

        @Volatile
        var isOpen: Boolean = true
            private set

        fun send(text: String) {
            sendFrame(opcode = 0x1, payload = text.toByteArray(StandardCharsets.UTF_8))
        }

        fun sendPong(payload: ByteArray) {
            sendFrame(opcode = 0xA, payload = payload)
        }

        fun close(code: Int = 1000, reason: String = "") {
            if (!isOpen) return
            isOpen = false
            runCatching {
                val reasonBytes = reason.toByteArray(StandardCharsets.UTF_8)
                val body = ByteArray(2 + reasonBytes.size)
                body[0] = ((code ushr 8) and 0xFF).toByte()
                body[1] = (code and 0xFF).toByte()
                System.arraycopy(reasonBytes, 0, body, 2, reasonBytes.size)
                sendFrame(opcode = 0x8, payload = body)
            }
            runCatching { socket.close() }
        }

        private fun sendFrame(opcode: Int, payload: ByteArray) {
            if (!isOpen || socket.isClosed) return
            synchronized(writeLock) {
                runCatching {
                    output.write(0x80 or (opcode and 0x0F))
                    val len = payload.size
                    when {
                        len <= 125 -> {
                            output.write(len)
                        }
                        len <= 65535 -> {
                            output.write(126)
                            output.write((len ushr 8) and 0xFF)
                            output.write(len and 0xFF)
                        }
                        else -> {
                            output.write(127)
                            val longLen = len.toLong()
                            for (shift in 56 downTo 0 step 8) {
                                output.write(((longLen ushr shift) and 0xFFL).toInt())
                            }
                        }
                    }
                    if (len > 0) {
                        output.write(payload)
                    }
                    output.flush()
                }.onFailure {
                    isOpen = false
                    runCatching { socket.close() }
                }
            }
        }

        internal fun inputStream(): InputStream = input
        internal fun outputStream(): BufferedOutputStream = output
        internal fun rawSocket(): Socket = socket
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var serverSocket: ServerSocket? = null
    private var acceptJob: Job? = null

    private val deviceSockets = ConcurrentHashMap<String, ClientConnection>()
    private val socketToDevice = ConcurrentHashMap<ClientConnection, String>()
    private val allConnections = ConcurrentHashMap.newKeySet<ClientConnection>()

    @Volatile
    var boundPort: Int = port
        private set

    fun start() {
        val ss = ServerSocket()
        ss.reuseAddress = true
        ss.bind(InetSocketAddress(port))
        serverSocket = ss
        boundPort = ss.localPort

        acceptJob = scope.launch {
            while (isActive && !ss.isClosed) {
                val raw = runCatching { ss.accept() }.getOrNull() ?: break
                launch { handleConnection(raw) }
            }
        }
    }

    fun stop(timeoutMs: Int = 500) {
        acceptJob?.cancel()
        acceptJob = null
        runCatching { serverSocket?.close() }
        serverSocket = null
        allConnections.toList().forEach { it.close(1001, "Server stopping") }
        allConnections.clear()
        deviceSockets.clear()
        socketToDevice.clear()
        scope.cancel()
    }

    fun registerAuthenticatedDevice(deviceId: String, socket: ClientConnection) {
        deviceSockets[deviceId] = socket
        socketToDevice[socket] = deviceId
    }

    fun getConnectedDeviceIds(): Set<String> = deviceSockets.keys.toSet()

    fun sendToDevice(deviceId: String, json: JSONObject): Boolean {
        val sock = deviceSockets[deviceId] ?: return false
        if (!sock.isOpen) return false
        sock.send(json.toString())
        return true
    }

    fun broadcastJson(json: JSONObject, excludeDeviceId: String? = null) {
        val payload = json.toString()
        for ((devId, sock) in deviceSockets) {
            if (devId != excludeDeviceId && sock.isOpen) {
                sock.send(payload)
            }
        }
    }

    fun kickDevice(deviceId: String) {
        val sock = deviceSockets.remove(deviceId)
        if (sock != null) {
            socketToDevice.remove(sock)
            allConnections.remove(sock)
            sock.close(4003, "Removed by host")
        }
    }

    private fun handleConnection(rawSocket: Socket) {
        rawSocket.tcpNoDelay = true
        val conn = ClientConnection(rawSocket)
        allConnections.add(conn)

        try {
            if (!performHandshake(conn)) {
                conn.close(1002, "Handshake failed")
                return
            }

            val fragmentedBuffer = ByteArrayOutputStream()
            var fragmentedOpcode = -1

            while (conn.isOpen && !rawSocket.isClosed) {
                val frame = readFrame(conn.inputStream()) ?: break
                val (fin, opcode, payload) = frame

                when (opcode) {
                    0x8 -> { // Close
                        break
                    }
                    0x9 -> { // Ping
                        conn.sendPong(payload)
                    }
                    0xA -> { // Pong
                        // Heartbeat acknowledged
                    }
                    0x1, 0x2 -> {
                        if (fin) {
                            if (opcode == 0x1) {
                                dispatchTextMessage(conn, String(payload, StandardCharsets.UTF_8))
                            }
                        } else {
                            fragmentedBuffer.reset()
                            fragmentedBuffer.write(payload)
                            fragmentedOpcode = opcode
                        }
                    }
                    0x0 -> { // Continuation
                        if (fragmentedOpcode != -1) {
                            fragmentedBuffer.write(payload)
                            if (fin) {
                                val full = fragmentedBuffer.toByteArray()
                                val origOp = fragmentedOpcode
                                fragmentedOpcode = -1
                                fragmentedBuffer.reset()
                                if (origOp == 0x1) {
                                    dispatchTextMessage(conn, String(full, StandardCharsets.UTF_8))
                                }
                            }
                        }
                    }
                }
            }
        } catch (_: Throwable) {
            // Connection terminated
        } finally {
            allConnections.remove(conn)
            val devId = socketToDevice.remove(conn)
            if (devId != null) {
                deviceSockets.remove(devId, conn)
            }
            conn.close(1000, "Disconnected")
            onClientDisconnected(devId)
        }
    }

    private fun dispatchTextMessage(conn: ClientConnection, message: String) {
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
            conn.send(pong.toString())
            return
        }

        val devId = socketToDevice[conn]
        onClientMessage(devId, conn, json)
    }

    private fun performHandshake(conn: ClientConnection): Boolean {
        val input = conn.inputStream()
        val requestLine = readHttpLine(input) ?: return false
        if (!requestLine.startsWith("GET ")) return false

        val headers = mutableMapOf<String, String>()
        while (true) {
            val line = readHttpLine(input) ?: return false
            if (line.isEmpty()) break
            val idx = line.indexOf(':')
            if (idx > 0) {
                headers[line.substring(0, idx).trim().lowercase()] = line.substring(idx + 1).trim()
            }
        }

        val wsKey = headers["sec-websocket-key"] ?: return false
        val acceptHash = MessageDigest.getInstance("SHA-1")
            .digest((wsKey + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").toByteArray(StandardCharsets.US_ASCII))
        val acceptKey = Base64.getEncoder().encodeToString(acceptHash)

        val response = "HTTP/1.1 101 Switching Protocols\r\n" +
            "Upgrade: websocket\r\n" +
            "Connection: Upgrade\r\n" +
            "Sec-WebSocket-Accept: $acceptKey\r\n\r\n"
        conn.outputStream().write(response.toByteArray(StandardCharsets.US_ASCII))
        conn.outputStream().flush()
        return true
    }

    private fun readHttpLine(input: InputStream): String? {
        val sb = StringBuilder()
        while (true) {
            val b = input.read()
            if (b == -1) return null
            if (b == '\n'.code) {
                if (sb.isNotEmpty() && sb[sb.length - 1] == '\r') {
                    sb.deleteCharAt(sb.length - 1)
                }
                return sb.toString()
            }
            sb.append(b.toChar())
            if (sb.length > 8192) return null
        }
    }

    private data class WsFrame(val fin: Boolean, val opcode: Int, val payload: ByteArray)

    private fun readFrame(input: InputStream): WsFrame? {
        val b0 = input.read()
        if (b0 == -1) return null
        val b1 = input.read()
        if (b1 == -1) return null

        val fin = (b0 and 0x80) != 0
        val opcode = b0 and 0x0F
        val masked = (b1 and 0x80) != 0
        var length = (b1 and 0x7F).toLong()

        if (length == 126L) {
            val hi = input.read()
            val lo = input.read()
            if (hi == -1 || lo == -1) return null
            length = ((hi shl 8) or lo).toLong()
        } else if (length == 127L) {
            var v = 0L
            for (i in 0 until 8) {
                val b = input.read()
                if (b == -1) return null
                v = (v shl 8) or b.toLong()
            }
            length = v
        }

        if (length < 0L || length > 16L * 1024L * 1024L) return null

        val maskKey = if (masked) {
            ByteArray(4).also { readFully(input, it) }
        } else {
            null
        }

        val payload = ByteArray(length.toInt())
        if (length > 0L) {
            readFully(input, payload)
        }

        if (maskKey != null) {
            for (i in payload.indices) {
                payload[i] = (payload[i].toInt() xor maskKey[i % 4].toInt()).toByte()
            }
        }
        return WsFrame(fin, opcode, payload)
    }

    private fun readFully(input: InputStream, dest: ByteArray) {
        var offset = 0
        while (offset < dest.size) {
            val read = input.read(dest, offset, dest.size - offset)
            if (read == -1) throw EOFException("Unexpected EOF in WebSocket frame")
            offset += read
        }
    }
}

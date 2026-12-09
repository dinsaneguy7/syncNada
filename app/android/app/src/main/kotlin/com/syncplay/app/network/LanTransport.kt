package com.syncplay.app.network

import android.content.Context
import android.net.Uri
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.os.SystemClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

data class LanDiscoveredSession(
    val serviceName: String,
    val sessionName: String,
    val hostIp: String,
    val wsPort: Int,
    val httpPort: Int,
    val hostName: String
)

/**
 * SHA-256 content-addressed file cache with Range resume and transfer cancellation.
 */
class TrackCacheStore(private val context: Context) {
    private val dir = File(context.cacheDir, "tracks").apply { mkdirs() }
    private val jobs = ConcurrentHashMap<String, Job>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    var onProgress: ((sha256: String, percent: Int, completed: Boolean) -> Unit)? = null

    fun getCached(sha256: String): File? {
        val f = File(dir, "$sha256.audio")
        return if (f.exists() && f.length() > 0L) f else null
    }

    fun targetFile(sha256: String): File = File(dir, "$sha256.audio")

    fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(64 * 1024)
        FileInputStream(file).use { input ->
            while (true) {
                val r = input.read(buf)
                if (r <= 0) break
                digest.update(buf, 0, r)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    suspend fun ingestUri(uri: Uri): Pair<String, File> = withContext(Dispatchers.IO) {
        val temp = File(dir, "in_${System.nanoTime()}.tmp")
        val digest = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(64 * 1024)
        context.contentResolver.openInputStream(uri)?.use { input ->
            FileOutputStream(temp).use { out ->
                while (true) {
                    val r = input.read(buf)
                    if (r <= 0) break
                    digest.update(buf, 0, r)
                    out.write(buf, 0, r)
                }
            }
        } ?: throw IllegalStateException("Cannot open audio file")
        val hash = digest.digest().joinToString("") { "%02x".format(it) }
        val finalFile = targetFile(hash)
        if (!finalFile.exists() || finalFile.length() == 0L) {
            if (!temp.renameTo(finalFile)) {
                temp.copyTo(finalFile, overwrite = true)
                temp.delete()
            }
        } else temp.delete()
        hash to finalFile
    }

    fun downloadAsync(
        sha256: String,
        url: String,
        expectedBytes: Long,
        client: OkHttpClient,
        onReady: (File) -> Unit,
        onError: (String) -> Unit
    ) {
        getCached(sha256)?.let {
            onProgress?.invoke(sha256, 100, true)
            onReady(it)
            return
        }
        if (jobs.containsKey(sha256)) return
        jobs[sha256] = scope.launch {
            try {
                val f = downloadWithRange(sha256, url, expectedBytes, client)
                jobs.remove(sha256)
                onReady(f)
            } catch (t: Throwable) {
                jobs.remove(sha256)
                onError(t.message ?: "Download failed")
            }
        }
    }

    suspend fun downloadWithRange(
        sha256: String,
        url: String,
        expectedBytes: Long,
        httpClient: OkHttpClient
    ): File = withContext(Dispatchers.IO) {
        getCached(sha256)?.let { return@withContext it }
        val part = File(dir, "$sha256.part")
        var existing = if (part.exists()) part.length() else 0L
        if (expectedBytes > 0L && existing > expectedBytes) {
            part.delete()
            existing = 0L
        }

        val req = Request.Builder().url(url).apply {
            if (existing > 0L) header("Range", "bytes=$existing-")
        }.build()

        val client = httpClient.newBuilder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .build()

        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful && resp.code != 206) {
                throw IllegalStateException("HTTP ${resp.code}")
            }
            val append = resp.code == 206 && existing > 0L
            if (!append && existing > 0L) {
                part.delete()
                existing = 0L
            }
            val body = resp.body ?: throw IllegalStateException("Empty body")
            val len = body.contentLength()
            val total = when {
                append && len > 0 -> existing + len
                len > 0 -> len
                expectedBytes > 0 -> expectedBytes
                else -> -1L
            }

            RandomAccessFile(part, "rw").use { raf ->
                if (append) raf.seek(existing) else raf.setLength(0L)
                var downloaded = existing
                val buf = ByteArray(64 * 1024)
                val stream = body.byteStream()
                var lastEmit = 0L
                while (true) {
                    val r = stream.read(buf)
                    if (r <= 0) break
                    raf.write(buf, 0, r)
                    downloaded += r
                    val now = System.currentTimeMillis()
                    if (now - lastEmit >= 150L) {
                        lastEmit = now
                        val pct = if (total > 0) ((downloaded * 100L) / total).toInt().coerceIn(0, 99) else 0
                        onProgress?.invoke(sha256, pct, false)
                    }
                }
            }
        }

        val actual = sha256(part)
        if (!actual.equals(sha256, ignoreCase = true)) {
            part.delete()
            throw IllegalStateException("SHA-256 mismatch")
        }
        val finalFile = targetFile(sha256)
        if (!part.renameTo(finalFile)) {
            part.copyTo(finalFile, overwrite = true)
            part.delete()
        }
        onProgress?.invoke(sha256, 100, true)
        finalFile
    }

    suspend fun uploadToHost(
        file: File,
        sha256: String,
        uploadUrl: String,
        client: OkHttpClient
    ): Boolean = withContext(Dispatchers.IO) {
        val req = Request.Builder()
            .url(uploadUrl)
            .header("X-Track-Sha256", sha256)
            .post(file.asRequestBody("application/octet-stream".toMediaTypeOrNull()))
            .build()
        client.newCall(req).execute().use { it.isSuccessful }
    }

    fun cancelExcept(keepHashes: Set<String>) {
        for (k in jobs.keys.toList()) {
            if (k !in keepHashes) jobs.remove(k)?.cancel()
        }
    }

    fun cancelAll() {
        jobs.values.forEach { it.cancel() }
        jobs.clear()
    }
}

/**
 * Pure-Kotlin HTTP/1.1 Range File Server for whole-song distribution and Pool/DJ uploads.
 */
class LanHttpServer(private val cache: TrackCacheStore) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var ss: ServerSocket? = null
    private var acceptJob: Job? = null

    @Volatile var port: Int = 0; private set

    fun start(preferredPort: Int = 8766): Int {
        stop()
        val socket = ServerSocket().apply {
            reuseAddress = true
            runCatching { bind(InetSocketAddress(preferredPort)) }
                .onFailure { bind(InetSocketAddress(0)) }
        }
        ss = socket
        port = socket.localPort
        acceptJob = scope.launch {
            while (isActive && !socket.isClosed) {
                val client = runCatching { socket.accept() }.getOrNull() ?: break
                launch { handle(client) }
            }
        }
        return port
    }

    fun stop() {
        acceptJob?.cancel()
        acceptJob = null
        runCatching { ss?.close() }
        ss = null
        port = 0
    }

    private fun handle(socket: Socket) {
        socket.use { sock ->
            sock.soTimeout = 30_000
            val input = BufferedInputStream(sock.getInputStream())
            val output = BufferedOutputStream(sock.getOutputStream())
            val reqLine = readLine(input) ?: return
            val parts = reqLine.split(" ")
            if (parts.size < 2) return
            val method = parts[0].uppercase()
            val path = parts[1]

            val headers = mutableMapOf<String, String>()
            while (true) {
                val line = readLine(input) ?: break
                if (line.isEmpty()) break
                val idx = line.indexOf(':')
                if (idx > 0) headers[line.substring(0, idx).trim().lowercase()] = line.substring(idx + 1).trim()
            }

            when {
                method == "GET" && path.startsWith("/tracks/") -> {
                    val sha = path.removePrefix("/tracks/").substringBefore('?').lowercase()
                    val f = if (sha.matches(Regex("^[a-f0-9]{64}$"))) cache.getCached(sha) else null
                    if (f == null) {
                        sendText(output, 404, "Not Found")
                        return
                    }
                    serveRange(f, headers["range"], output)
                }
                method == "POST" && path == "/tracks/upload" -> {
                    val sha = headers["x-track-sha256"]?.lowercase().orEmpty()
                    val len = headers["content-length"]?.toLongOrNull() ?: -1L
                    if (!sha.matches(Regex("^[a-f0-9]{64}$")) || len <= 0L) {
                        sendText(output, 400, "Bad Request")
                        return
                    }
                    receiveUpload(input, sha, len, output)
                }
                else -> sendText(output, 404, "Not Found")
            }
        }
    }

    private fun serveRange(file: File, rangeHeader: String?, output: OutputStream) {
        val total = file.length()
        var start = 0L
        var end = total - 1L
        var partial = false
        if (rangeHeader != null && rangeHeader.startsWith("bytes=")) {
            val bounds = rangeHeader.removePrefix("bytes=").trim().split("-")
            val s = bounds.getOrNull(0)?.toLongOrNull()
            val e = bounds.getOrNull(1)?.toLongOrNull()
            if (s != null && s in 0 until total) {
                start = s
                end = (e ?: (total - 1L)).coerceIn(start, total - 1L)
                partial = true
            }
        }
        val length = (end - start) + 1L
        val status = if (partial) "206 Partial Content" else "200 OK"
        val hdr = buildString {
            append("HTTP/1.1 ").append(status).append("\r\n")
            append("Content-Type: application/octet-stream\r\n")
            append("Accept-Ranges: bytes\r\n")
            append("Content-Length: ").append(length).append("\r\n")
            if (partial) append("Content-Range: bytes ").append(start).append("-").append(end).append("/").append(total).append("\r\n")
            append("Connection: close\r\n\r\n")
        }
        output.write(hdr.toByteArray(StandardCharsets.US_ASCII))
        output.flush()
        FileInputStream(file).use { fis ->
            var skip = start
            while (skip > 0L) {
                val s = fis.skip(skip)
                if (s <= 0L) break
                skip -= s
            }
            val buf = ByteArray(64 * 1024)
            var rem = length
            while (rem > 0L) {
                val r = fis.read(buf, 0, minOf(buf.size.toLong(), rem).toInt())
                if (r <= 0) break
                output.write(buf, 0, r)
                rem -= r
            }
        }
        output.flush()
    }

    private fun receiveUpload(input: InputStream, expectedSha: String, len: Long, output: OutputStream) {
        val tmp = File.createTempFile("up_$expectedSha", ".tmp")
        val digest = MessageDigest.getInstance("SHA-256")
        try {
            FileOutputStream(tmp).use { fos ->
                val buf = ByteArray(64 * 1024)
                var rem = len
                while (rem > 0L) {
                    val r = input.read(buf, 0, minOf(buf.size.toLong(), rem).toInt())
                    if (r <= 0) break
                    digest.update(buf, 0, r)
                    fos.write(buf, 0, r)
                    rem -= r
                }
            }
            val actual = digest.digest().joinToString("") { "%02x".format(it) }
            if (actual != expectedSha) {
                tmp.delete()
                sendText(output, 400, "Hash Mismatch")
                return
            }
            val dest = cache.targetFile(expectedSha)
            if (!dest.exists() && !tmp.renameTo(dest)) {
                tmp.copyTo(dest, overwrite = true)
            }
            tmp.delete()
            sendText(output, 200, "OK")
        } catch (t: Throwable) {
            tmp.delete()
            sendText(output, 500, t.message ?: "Error")
        }
    }

    private fun sendText(out: OutputStream, code: Int, msg: String) {
        val b = msg.toByteArray(StandardCharsets.UTF_8)
        val resp = "HTTP/1.1 $code $msg\r\nContent-Length: ${b.size}\r\nConnection: close\r\n\r\n"
        out.write(resp.toByteArray(StandardCharsets.US_ASCII))
        out.write(b)
        out.flush()
    }

    private fun readLine(input: InputStream): String? {
        val sb = StringBuilder()
        while (true) {
            val b = input.read()
            if (b == -1) return if (sb.isEmpty()) null else sb.toString()
            if (b == '\n'.code) {
                if (sb.isNotEmpty() && sb[sb.length - 1] == '\r') sb.deleteCharAt(sb.length - 1)
                return sb.toString()
            }
            sb.append(b.toChar())
            if (sb.length > 8192) return sb.toString()
        }
    }
}

/**
 * Pure-Kotlin RFC 6455 WebSocket Server (zero third-party server dependencies).
 */
class LanWsServer(
    private val port: Int,
    private val clockNowNanos: () -> Long = { SystemClock.elapsedRealtimeNanos() },
    private val onMessage: (deviceId: String?, conn: Conn, json: JSONObject) -> Unit,
    private val onDisconnected: (deviceId: String?) -> Unit
) {
    class Conn(private val socket: Socket) {
        private val input = BufferedInputStream(socket.getInputStream())
        private val output = BufferedOutputStream(socket.getOutputStream())
        private val lock = Any()
        @Volatile var isOpen = true; private set

        fun send(text: String) = sendFrame(0x1, text.toByteArray(StandardCharsets.UTF_8))

        fun close(code: Int = 1000, reason: String = "") {
            if (!isOpen) return
            isOpen = false
            runCatching {
                val rb = reason.toByteArray(StandardCharsets.UTF_8)
                val body = ByteArray(2 + rb.size)
                body[0] = ((code ushr 8) and 0xFF).toByte()
                body[1] = (code and 0xFF).toByte()
                System.arraycopy(rb, 0, body, 2, rb.size)
                sendFrame(0x8, body)
            }
            runCatching { socket.close() }
        }

        internal fun sendFrame(opcode: Int, payload: ByteArray) {
            if (!isOpen || socket.isClosed) return
            synchronized(lock) {
                runCatching {
                    output.write(0x80 or (opcode and 0x0F))
                    val len = payload.size
                    when {
                        len <= 125 -> output.write(len)
                        len <= 65535 -> {
                            output.write(126)
                            output.write((len ushr 8) and 0xFF)
                            output.write(len and 0xFF)
                        }
                        else -> {
                            output.write(127)
                            val ll = len.toLong()
                            for (shift in 56 downTo 0 step 8) output.write(((ll ushr shift) and 0xFFL).toInt())
                        }
                    }
                    if (len > 0) output.write(payload)
                    output.flush()
                }.onFailure {
                    isOpen = false
                    runCatching { socket.close() }
                }
            }
        }

        internal fun input() = input
        internal fun output() = output
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var ss: ServerSocket? = null
    private var acceptJob: Job? = null
    private val deviceConns = ConcurrentHashMap<String, Conn>()
    private val connToDevice = ConcurrentHashMap<Conn, String>()
    private val allConns = ConcurrentHashMap.newKeySet<Conn>()

    @Volatile var boundPort: Int = port; private set

    fun start(): Int {
        val s = ServerSocket().apply {
            reuseAddress = true
            runCatching { bind(InetSocketAddress(port)) }.onFailure { bind(InetSocketAddress(0)) }
        }
        ss = s
        boundPort = s.localPort
        acceptJob = scope.launch {
            while (isActive && !s.isClosed) {
                val raw = runCatching { s.accept() }.getOrNull() ?: break
                launch { handle(raw) }
            }
        }
        return boundPort
    }

    fun stop() {
        acceptJob?.cancel()
        acceptJob = null
        runCatching { ss?.close() }
        ss = null
        allConns.toList().forEach { it.close(1001, "Stopping") }
        allConns.clear()
        deviceConns.clear()
        connToDevice.clear()
        scope.cancel()
    }

    fun registerDevice(deviceId: String, conn: Conn) {
        deviceConns[deviceId] = conn
        connToDevice[conn] = deviceId
    }

    fun sendTo(deviceId: String, json: JSONObject): Boolean {
        val c = deviceConns[deviceId] ?: return false
        if (!c.isOpen) return false
        c.send(json.toString())
        return true
    }

    fun broadcast(json: JSONObject, excludeId: String? = null) {
        val text = json.toString()
        for ((id, c) in deviceConns) {
            if (id != excludeId && c.isOpen) c.send(text)
        }
    }

    fun kick(deviceId: String) {
        val c = deviceConns.remove(deviceId) ?: return
        connToDevice.remove(c)
        allConns.remove(c)
        c.close(4003, "Removed by host")
    }

    private fun handle(raw: Socket) {
        raw.tcpNoDelay = true
        val conn = Conn(raw)
        allConns.add(conn)
        try {
            if (!handshake(conn)) {
                conn.close(1002, "Bad handshake")
                return
            }
            val fragBuf = ByteArrayOutputStream()
            var fragOp = -1
            while (conn.isOpen && !raw.isClosed) {
                val frame = readFrame(conn.input()) ?: break
                when (frame.opcode) {
                    0x8 -> break
                    0x9 -> conn.sendFrame(0xA, frame.payload)
                    0xA -> {}
                    0x1, 0x2 -> {
                        if (frame.fin) {
                            if (frame.opcode == 0x1) dispatch(conn, String(frame.payload, StandardCharsets.UTF_8))
                        } else {
                            fragBuf.reset()
                            fragBuf.write(frame.payload)
                            fragOp = frame.opcode
                        }
                    }
                    0x0 -> if (fragOp != -1) {
                        fragBuf.write(frame.payload)
                        if (frame.fin) {
                            val op = fragOp
                            fragOp = -1
                            val all = fragBuf.toByteArray()
                            fragBuf.reset()
                            if (op == 0x1) dispatch(conn, String(all, StandardCharsets.UTF_8))
                        }
                    }
                }
            }
        } catch (_: Throwable) {
        } finally {
            allConns.remove(conn)
            val devId = connToDevice.remove(conn)
            if (devId != null) deviceConns.remove(devId, conn)
            conn.close()
            onDisconnected(devId)
        }
    }

    private fun dispatch(conn: Conn, raw: String) {
        val t2 = clockNowNanos()
        val json = runCatching { JSONObject(raw) }.getOrNull() ?: return
        if (json.optString("type") == "ping") {
            val t3 = clockNowNanos()
            val payload = json.optJSONObject("payload") ?: JSONObject()
            val pong = JSONObject().apply {
                put("v", 1)
                put("type", "pong")
                put("sessionId", json.optString("sessionId"))
                put("epoch", json.optInt("epoch", 1))
                put("seq", json.optInt("seq", 0))
                put("senderId", "host")
                put("hostTimeNanos", t3)
                put("payload", JSONObject().apply {
                    put("t1", payload.optLong("t1", 0L))
                    put("t2", t2)
                    put("t3", t3)
                })
            }
            conn.send(pong.toString())
            return
        }
        onMessage(connToDevice[conn], conn, json)
    }

    private fun handshake(conn: Conn): Boolean {
        val inp = conn.input()
        val line0 = readHttpLine(inp) ?: return false
        if (!line0.startsWith("GET ")) return false
        val hdrs = mutableMapOf<String, String>()
        while (true) {
            val l = readHttpLine(inp) ?: return false
            if (l.isEmpty()) break
            val i = l.indexOf(':')
            if (i > 0) hdrs[l.substring(0, i).trim().lowercase()] = l.substring(i + 1).trim()
        }
        val key = hdrs["sec-websocket-key"] ?: return false
        val accept = Base64.getEncoder().encodeToString(
            MessageDigest.getInstance("SHA-1")
                .digest((key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").toByteArray(StandardCharsets.US_ASCII))
        )
        val resp = "HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Accept: $accept\r\n\r\n"
        conn.output().write(resp.toByteArray(StandardCharsets.US_ASCII))
        conn.output().flush()
        return true
    }

    private fun readHttpLine(inp: InputStream): String? {
        val sb = StringBuilder()
        while (true) {
            val b = inp.read()
            if (b == -1) return null
            if (b == '\n'.code) {
                if (sb.isNotEmpty() && sb[sb.length - 1] == '\r') sb.deleteCharAt(sb.length - 1)
                return sb.toString()
            }
            sb.append(b.toChar())
            if (sb.length > 8192) return null
        }
    }

    private data class Frame(val fin: Boolean, val opcode: Int, val payload: ByteArray)

    private fun readFrame(inp: InputStream): Frame? {
        val b0 = inp.read(); if (b0 == -1) return null
        val b1 = inp.read(); if (b1 == -1) return null
        val fin = (b0 and 0x80) != 0
        val op = b0 and 0x0F
        val masked = (b1 and 0x80) != 0
        var len = (b1 and 0x7F).toLong()
        if (len == 126L) {
            val hi = inp.read(); val lo = inp.read()
            if (hi == -1 || lo == -1) return null
            len = ((hi shl 8) or lo).toLong()
        } else if (len == 127L) {
            var v = 0L
            for (i in 0 until 8) {
                val b = inp.read(); if (b == -1) return null
                v = (v shl 8) or b.toLong()
            }
            len = v
        }
        if (len < 0L || len > 16L * 1024L * 1024L) return null
        val mask = if (masked) ByteArray(4).also { readFully(inp, it) } else null
        val payload = ByteArray(len.toInt())
        if (len > 0L) readFully(inp, payload)
        if (mask != null) {
            for (i in payload.indices) payload[i] = (payload[i].toInt() xor mask[i % 4].toInt()).toByte()
        }
        return Frame(fin, op, payload)
    }

    private fun readFully(inp: InputStream, dst: ByteArray) {
        var off = 0
        while (off < dst.size) {
            val r = inp.read(dst, off, dst.size - off)
            if (r == -1) throw EOFException("EOF")
            off += r
        }
    }
}

class LanWsClient(
    private val clientProvider: () -> OkHttpClient,
    private val onConnected: () -> Unit,
    private val onMessage: (JSONObject) -> Unit,
    private val onDisconnected: (String?) -> Unit
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile private var url: String? = null
    @Volatile private var active = false
    @Volatile private var ws: WebSocket? = null
    private var reconnectJob: Job? = null
    private var backoffMs = 500L

    fun connect(wsUrl: String) {
        url = wsUrl
        active = true
        backoffMs = 500L
        open(wsUrl)
    }

    fun send(json: JSONObject): Boolean = ws?.send(json.toString()) == true

    fun disconnect() {
        active = false
        reconnectJob?.cancel()
        reconnectJob = null
        runCatching { ws?.close(1000, "Leave") }
        ws = null
    }

    private fun open(target: String) {
        runCatching { ws?.cancel() }
        val c = clientProvider().newBuilder()
            .pingInterval(8, TimeUnit.SECONDS)
            .connectTimeout(5, TimeUnit.SECONDS)
            .build()
        ws = c.newWebSocket(Request.Builder().url(target).build(), object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                backoffMs = 500L
                onConnected()
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                runCatching { JSONObject(text) }.getOrNull()?.let(onMessage)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                if (ws === webSocket) ws = null
                onDisconnected(reason)
                if (active && code != 4003) scheduleReconnect()
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (ws === webSocket) ws = null
                onDisconnected(t.message)
                if (active) scheduleReconnect()
            }
        })
    }

    private fun scheduleReconnect() {
        if (reconnectJob?.isActive == true) return
        val target = url ?: return
        reconnectJob = scope.launch {
            delay(backoffMs)
            backoffMs = (backoffMs * 2L).coerceAtMost(10_000L)
            if (isActive && active) open(target)
        }
    }
}

class LanMdnsDiscovery(context: Context) {
    companion object {
        const val SERVICE_TYPE = "_syncplay._tcp."
    }

    private val nsd = context.getSystemService(Context.NSD_SERVICE) as NsdManager
    private var regListener: NsdManager.RegistrationListener? = null
    private var discListener: NsdManager.DiscoveryListener? = null

    private val _sessions = MutableStateFlow<List<LanDiscoveredSession>>(emptyList())
    val sessions: StateFlow<List<LanDiscoveredSession>> = _sessions.asStateFlow()

    fun register(
        sessionId: String,
        sessionName: String,
        hostIp: String,
        wsPort: Int,
        httpPort: Int,
        hostName: String
    ) {
        unregister()
        val info = NsdServiceInfo().apply {
            serviceName = "SyncPlay-${sessionId.take(6)}"
            serviceType = SERVICE_TYPE
            port = wsPort
            setAttribute("sname", sessionName.take(32))
            setAttribute("hip", hostIp)
            setAttribute("http", httpPort.toString())
            setAttribute("host", hostName.take(24))
        }
        val listener = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(serviceInfo: NsdServiceInfo) {}
            override fun onRegistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {}
            override fun onServiceUnregistered(serviceInfo: NsdServiceInfo) {}
            override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {}
        }
        regListener = listener
        runCatching { nsd.registerService(info, NsdManager.PROTOCOL_DNS_SD, listener) }
    }

    fun unregister() {
        regListener?.let { runCatching { nsd.unregisterService(it) } }
        regListener = null
    }

    fun startDiscovery() {
        stopDiscovery()
        _sessions.value = emptyList()
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(regType: String) {}
            override fun onServiceFound(service: NsdServiceInfo) {
                if (service.serviceType.contains("_syncplay")) resolve(service)
            }
            override fun onServiceLost(service: NsdServiceInfo) {
                _sessions.value = _sessions.value.filterNot { it.serviceName == service.serviceName }
            }
            override fun onDiscoveryStopped(serviceType: String) {}
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                runCatching { nsd.stopServiceDiscovery(this) }
            }
            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {}
        }
        discListener = listener
        runCatching { nsd.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener) }
    }

    fun stopDiscovery() {
        discListener?.let { runCatching { nsd.stopServiceDiscovery(it) } }
        discListener = null
    }

    @Suppress("DEPRECATION")
    private fun resolve(service: NsdServiceInfo) {
        runCatching {
            nsd.resolveService(service, object : NsdManager.ResolveListener {
                override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {}
                override fun onServiceResolved(info: NsdServiceInfo) {
                    val resolvedIp = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                        info.hostAddresses.firstOrNull()?.hostAddress ?: info.host?.hostAddress
                    } else info.host?.hostAddress
                    val attrs = info.attributes ?: emptyMap()
                    fun attr(k: String, d: String) =
                        attrs[k]?.let { String(it, StandardCharsets.UTF_8) } ?: d
                    val ip = attr("hip", "").ifBlank { resolvedIp ?: "" }
                    if (ip.isBlank()) return
                    val item = LanDiscoveredSession(
                        serviceName = info.serviceName,
                        sessionName = attr("sname", info.serviceName),
                        hostIp = ip,
                        wsPort = info.port,
                        httpPort = attr("http", (info.port + 1).toString()).toIntOrNull() ?: (info.port + 1),
                        hostName = attr("host", "Host")
                    )
                    _sessions.value = _sessions.value.filterNot { it.serviceName == item.serviceName } + item
                }
            })
        }
    }
}

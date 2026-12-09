package com.syncnada.app.network

import com.syncnada.app.cache.TrackCacheManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.security.MessageDigest

/**
 * Authenticated local HTTP/1.1 file server supporting Range requests (206 Partial Content)
 * for interrupted-transfer recovery and streaming DJ track uploads.
 * Only serves tracks matching active session SHA-256 grants and valid bearer tokens.
 */
class LocalHttpFileServer(
    private val cacheManager: TrackCacheManager
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var serverSocket: ServerSocket? = null
    private var acceptJob: Job? = null

    @Volatile
    var port: Int = 0
        private set

    @Volatile
    private var activeSessionToken: String = ""

    @Volatile
    var onTrackUploaded: ((sha256: String, file: File) -> Unit)? = null

    fun start(preferredPort: Int = 8766, sessionToken: String): Int {
        stop()
        activeSessionToken = sessionToken
        val ss = ServerSocket()
        ss.reuseAddress = true
        try {
            ss.bind(InetSocketAddress(preferredPort))
        } catch (_: Throwable) {
            ss.bind(InetSocketAddress(0))
        }
        serverSocket = ss
        port = ss.localPort

        acceptJob = scope.launch {
            while (isActive && !ss.isClosed) {
                val client = runCatching { ss.accept() }.getOrNull() ?: break
                launch { handleClient(client) }
            }
        }
        return port
    }

    fun updateSessionToken(token: String) {
        activeSessionToken = token
    }

    fun stop() {
        acceptJob?.cancel()
        acceptJob = null
        runCatching { serverSocket?.close() }
        serverSocket = null
        port = 0
    }

    private fun handleClient(socket: Socket) {
        socket.use { sock ->
            sock.soTimeout = 30_000
            val input = BufferedInputStream(sock.getInputStream())
            val output = BufferedOutputStream(sock.getOutputStream())

            val requestLine = readLineAscii(input) ?: return
            val parts = requestLine.split(" ")
            if (parts.size < 2) {
                sendSimple(output, 400, "Bad Request")
                return
            }
            val method = parts[0].uppercase()
            val path = parts[1]

            val headers = mutableMapOf<String, String>()
            while (true) {
                val line = readLineAscii(input) ?: break
                if (line.isEmpty()) break
                val idx = line.indexOf(':')
                if (idx > 0) {
                    headers[line.substring(0, idx).trim().lowercase()] =
                        line.substring(idx + 1).trim()
                }
            }

            val auth = headers["authorization"].orEmpty()
            val expectedAuth = "Bearer $activeSessionToken"
            if (activeSessionToken.isEmpty() || auth != expectedAuth) {
                sendSimple(output, 401, "Unauthorized")
                return
            }

            when {
                method == "GET" && path.startsWith("/tracks/") -> {
                    val sha = path.removePrefix("/tracks/").substringBefore('?')
                    if (!sha.matches(Regex("^[a-fA-F0-9]{64}$"))) {
                        sendSimple(output, 400, "Invalid Track Hash")
                        return
                    }
                    val file = cacheManager.getCachedFile(sha.lowercase())
                    if (file == null || !file.exists()) {
                        sendSimple(output, 404, "Track Not Cached")
                        return
                    }
                    serveFileWithRange(file, headers["range"], output)
                }

                method == "POST" && path == "/tracks/upload" -> {
                    val expectedSha = headers["x-track-sha256"]?.lowercase().orEmpty()
                    val contentLength = headers["content-length"]?.toLongOrNull() ?: -1L
                    if (!expectedSha.matches(Regex("^[a-f0-9]{64}$")) || contentLength <= 0L) {
                        sendSimple(output, 400, "Missing X-Track-Sha256 or Content-Length")
                        return
                    }
                    handleUpload(input, expectedSha, contentLength, output)
                }

                else -> sendSimple(output, 404, "Not Found")
            }
        }
    }

    private fun serveFileWithRange(file: File, rangeHeader: String?, output: OutputStream) {
        val totalLen = file.length()
        var start = 0L
        var end = totalLen - 1L
        var isPartial = false

        if (rangeHeader != null && rangeHeader.startsWith("bytes=")) {
            val spec = rangeHeader.removePrefix("bytes=").trim()
            val bounds = spec.split("-")
            val parsedStart = bounds.getOrNull(0)?.toLongOrNull()
            val parsedEnd = bounds.getOrNull(1)?.toLongOrNull()
            if (parsedStart != null && parsedStart in 0 until totalLen) {
                start = parsedStart
                end = (parsedEnd ?: (totalLen - 1L)).coerceIn(start, totalLen - 1L)
                isPartial = true
            }
        }

        val length = (end - start) + 1L
        val status = if (isPartial) "206 Partial Content" else "200 OK"
        val headerBuilder = StringBuilder()
            .append("HTTP/1.1 ").append(status).append("\r\n")
            .append("Content-Type: application/octet-stream\r\n")
            .append("Accept-Ranges: bytes\r\n")
            .append("Content-Length: ").append(length).append("\r\n")
        if (isPartial) {
            headerBuilder.append("Content-Range: bytes ").append(start).append("-").append(end)
                .append("/").append(totalLen).append("\r\n")
        }
        headerBuilder.append("Connection: close\r\n\r\n")

        output.write(headerBuilder.toString().toByteArray(StandardCharsets.US_ASCII))
        output.flush()

        FileInputStream(file).use { fis ->
            if (start > 0L) {
                var skipped = 0L
                while (skipped < start) {
                    val s = fis.skip(start - skipped)
                    if (s <= 0) break
                    skipped += s
                }
            }
            val buf = ByteArray(64 * 1024)
            var remaining = length
            while (remaining > 0L) {
                val toRead = minOf(buf.size.toLong(), remaining).toInt()
                val read = fis.read(buf, 0, toRead)
                if (read <= 0) break
                output.write(buf, 0, read)
                remaining -= read
            }
        }
        output.flush()
    }

    private fun handleUpload(
        input: InputStream,
        expectedSha: String,
        contentLength: Long,
        output: OutputStream
    ) {
        val tempFile = File.createTempFile("upload_$expectedSha", ".tmp")
        val digest = MessageDigest.getInstance("SHA-256")
        try {
            FileOutputStream(tempFile).use { fos ->
                val buf = ByteArray(64 * 1024)
                var remaining = contentLength
                while (remaining > 0L) {
                    val toRead = minOf(buf.size.toLong(), remaining).toInt()
                    val read = input.read(buf, 0, toRead)
                    if (read <= 0) break
                    digest.update(buf, 0, read)
                    fos.write(buf, 0, read)
                    remaining -= read
                }
            }
            val actualSha = digest.digest().joinToString("") { "%02x".format(it) }
            if (actualSha != expectedSha) {
                tempFile.delete()
                sendSimple(output, 400, "SHA-256 mismatch")
                return
            }
            val dest = cacheManager.getTargetFile(expectedSha)
            if (!dest.exists()) {
                if (!tempFile.renameTo(dest)) {
                    tempFile.copyTo(dest, overwrite = true)
                    tempFile.delete()
                }
            } else {
                tempFile.delete()
            }
            onTrackUploaded?.invoke(expectedSha, dest)
            sendSimple(output, 200, "OK")
        } catch (t: Throwable) {
            tempFile.delete()
            sendSimple(output, 500, t.message ?: "Upload failed")
        }
    }

    private fun sendSimple(output: OutputStream, code: Int, message: String) {
        val body = message.toByteArray(StandardCharsets.UTF_8)
        val resp = "HTTP/1.1 $code $message\r\n" +
            "Content-Type: text/plain; charset=utf-8\r\n" +
            "Content-Length: ${body.size}\r\n" +
            "Connection: close\r\n\r\n"
        output.write(resp.toByteArray(StandardCharsets.US_ASCII))
        output.write(body)
        output.flush()
    }

    private fun readLineAscii(input: InputStream): String? {
        val sb = StringBuilder()
        var prevCr = false
        while (true) {
            val b = input.read()
            if (b == -1) return if (sb.isEmpty()) null else sb.toString()
            if (b == '\n'.code) {
                if (prevCr && sb.isNotEmpty() && sb[sb.length - 1] == '\r') {
                    sb.deleteCharAt(sb.length - 1)
                }
                return sb.toString()
            }
            prevCr = (b == '\r'.code)
            sb.append(b.toChar())
            if (sb.length > 8192) return sb.toString()
        }
    }
}

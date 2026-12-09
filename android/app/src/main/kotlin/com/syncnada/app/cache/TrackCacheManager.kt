package com.syncnada.app.cache

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

data class TransferProgress(
    val sha256: String,
    val bytesRead: Long,
    val totalBytes: Long,
    val percent: Int,
    val completed: Boolean,
    val error: String? = null
)

/**
 * SHA-256 content-addressed audio cache supporting:
 * - Zero duplicate downloads
 * - HTTP Range interrupted-transfer recovery (.part files)
 * - Immediate transfer cancellation when switching songs
 * - Prefetching upcoming queue tracks
 * - Streaming upload from DJ devices to the Primary Coordinator
 */
class TrackCacheManager(private val context: Context) {

    private val cacheRoot = File(context.cacheDir, "tracks").apply { mkdirs() }
    private val activeJobs = ConcurrentHashMap<String, Job>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    var onProgress: ((TransferProgress) -> Unit)? = null

    fun getCachedFile(sha256: String): File? {
        val f = File(cacheRoot, "$sha256.audio")
        return if (f.exists() && f.length() > 0L) f else null
    }

    fun getTargetFile(sha256: String): File = File(cacheRoot, "$sha256.audio")

    fun computeSha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(64 * 1024)
        FileInputStream(file).use { input ->
            while (true) {
                val read = input.read(buf)
                if (read <= 0) break
                digest.update(buf, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    /**
     * Copies a SAF content:// URI into the local SHA-256 cache without holding the entire file in RAM.
     */
    suspend fun ingestContentUri(uri: Uri): Pair<String, File> = withContext(Dispatchers.IO) {
        val temp = File(cacheRoot, "ingest_${System.nanoTime()}.tmp")
        val digest = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(64 * 1024)
        context.contentResolver.openInputStream(uri)?.use { input ->
            FileOutputStream(temp).use { out ->
                while (true) {
                    val read = input.read(buf)
                    if (read <= 0) break
                    digest.update(buf, 0, read)
                    out.write(buf, 0, read)
                }
            }
        } ?: throw IllegalStateException("Unable to read selected audio file")

        val hash = digest.digest().joinToString("") { "%02x".format(it) }
        val finalFile = getTargetFile(hash)
        if (!finalFile.exists() || finalFile.length() == 0L) {
            temp.renameTo(finalFile)
        } else {
            temp.delete()
        }
        hash to finalFile
    }

    fun downloadTrackAsync(
        sha256: String,
        url: String,
        sessionToken: String,
        expectedBytes: Long,
        httpClient: OkHttpClient,
        onReady: (File) -> Unit,
        onError: (String) -> Unit
    ) {
        val existing = getCachedFile(sha256)
        if (existing != null) {
            onProgress?.invoke(TransferProgress(sha256, existing.length(), existing.length(), 100, true))
            onReady(existing)
            return
        }

        if (activeJobs.containsKey(sha256)) return

        val job = scope.launch {
            try {
                val file = downloadWithResume(sha256, url, sessionToken, expectedBytes, httpClient)
                activeJobs.remove(sha256)
                onReady(file)
            } catch (_: CancellationException) {
                activeJobs.remove(sha256)
            } catch (t: Throwable) {
                activeJobs.remove(sha256)
                val msg = t.message ?: "Download error"
                onProgress?.invoke(TransferProgress(sha256, 0L, expectedBytes, 0, false, msg))
                onError(msg)
            }
        }
        activeJobs[sha256] = job
    }

    suspend fun downloadWithResume(
        sha256: String,
        url: String,
        sessionToken: String,
        expectedBytes: Long,
        httpClient: OkHttpClient
    ): File = withContext(Dispatchers.IO) {
        getCachedFile(sha256)?.let { return@withContext it }

        val partFile = File(cacheRoot, "$sha256.part")
        var existingBytes = if (partFile.exists()) partFile.length() else 0L
        if (expectedBytes > 0 && existingBytes > expectedBytes) {
            partFile.delete()
            existingBytes = 0L
        }

        val reqBuilder = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $sessionToken")
        if (existingBytes > 0L) {
            reqBuilder.header("Range", "bytes=$existingBytes-")
        }

        val client = httpClient.newBuilder()
            .readTimeout(30, TimeUnit.SECONDS)
            .connectTimeout(10, TimeUnit.SECONDS)
            .build()

        client.newCall(reqBuilder.build()).execute().use { resp ->
            if (!resp.isSuccessful && resp.code != 206) {
                throw IllegalStateException("HTTP ${resp.code} while fetching track")
            }
            val append = resp.code == 206 && existingBytes > 0L
            if (!append && existingBytes > 0L) {
                partFile.delete()
                existingBytes = 0L
            }

            val body = resp.body ?: throw IllegalStateException("Empty response body")
            val contentLength = body.contentLength()
            val total = when {
                append && contentLength > 0 -> existingBytes + contentLength
                contentLength > 0 -> contentLength
                expectedBytes > 0 -> expectedBytes
                else -> -1L
            }

            RandomAccessFile(partFile, "rw").use { raf ->
                if (append) raf.seek(existingBytes) else raf.setLength(0L)
                var downloaded = existingBytes
                val buf = ByteArray(64 * 1024)
                val stream = body.byteStream()
                var lastReportMs = 0L

                while (true) {
                    val read = stream.read(buf)
                    if (read <= 0) break
                    raf.write(buf, 0, read)
                    downloaded += read

                    val now = System.currentTimeMillis()
                    if (now - lastReportMs >= 150L) {
                        lastReportMs = now
                        val pct = if (total > 0) ((downloaded * 100L) / total).toInt().coerceIn(0, 99) else 0
                        onProgress?.invoke(TransferProgress(sha256, downloaded, total, pct, false))
                    }
                }
            }
        }

        val computed = computeSha256(partFile)
        if (!computed.equals(sha256, ignoreCase = true)) {
            partFile.delete()
            throw IllegalStateException("SHA-256 verification failed for downloaded track")
        }

        val finalFile = getTargetFile(sha256)
        if (!partFile.renameTo(finalFile)) {
            partFile.copyTo(finalFile, overwrite = true)
            partFile.delete()
        }
        onProgress?.invoke(TransferProgress(sha256, finalFile.length(), finalFile.length(), 100, true))
        finalFile
    }

    suspend fun uploadTrackToCoordinator(
        file: File,
        sha256: String,
        uploadUrl: String,
        sessionToken: String,
        httpClient: OkHttpClient
    ): Boolean = withContext(Dispatchers.IO) {
        val req = Request.Builder()
            .url(uploadUrl)
            .header("Authorization", "Bearer $sessionToken")
            .header("X-Track-Sha256", sha256)
            .post(file.asRequestBody("application/octet-stream".toMediaTypeOrNull()))
            .build()
        httpClient.newCall(req).execute().use { it.isSuccessful }
    }

    fun cancelTransfer(sha256: String) {
        activeJobs.remove(sha256)?.cancel()
    }

    fun cancelAllExcept(keepSha256Set: Set<String>) {
        val keys = activeJobs.keys.toList()
        for (k in keys) {
            if (k !in keepSha256Set) {
                activeJobs.remove(k)?.cancel()
            }
        }
    }

    fun cancelAll() {
        activeJobs.values.forEach { it.cancel() }
        activeJobs.clear()
    }
}

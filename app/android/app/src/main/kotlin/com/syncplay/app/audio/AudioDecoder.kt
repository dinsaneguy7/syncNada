package com.syncplay.app.audio

import android.content.ContentUris
import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.MediaStore
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

data class AudioMetadata(
    val title: String,
    val artist: String,
    val durationMs: Long,
    val mimeType: String,
    val artworkBytes: ByteArray?
)

data class DecodedAudioFormat(
    val sampleRate: Int,
    val channelCount: Int,
    val durationUs: Long
)

class AudioDecoder {

    companion object {
        fun scanMediaStore(context: Context): JSONArray {
            val results = JSONArray()
            val projection = arrayOf(
                MediaStore.Audio.Media._ID,
                MediaStore.Audio.Media.TITLE,
                MediaStore.Audio.Media.ARTIST,
                MediaStore.Audio.Media.DURATION,
                MediaStore.Audio.Media.SIZE,
                MediaStore.Audio.Media.MIME_TYPE,
                MediaStore.Audio.Media.DISPLAY_NAME
            )
            val supportedExt = setOf("mp3", "aac", "m4a", "wav", "flac", "ogg", "opus")
            runCatching {
                context.contentResolver.query(
                    MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                    projection,
                    "${MediaStore.Audio.Media.SIZE} > 0",
                    null,
                    "${MediaStore.Audio.Media.TITLE} COLLATE NOCASE ASC"
                )?.use { cursor ->
                    val idCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
                    val titleCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
                    val artistCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
                    val durCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)
                    val sizeCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.SIZE)
                    val mimeCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.MIME_TYPE)
                    val nameCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DISPLAY_NAME)

                    while (cursor.moveToNext()) {
                        val id = cursor.getLong(idCol)
                        val displayName = cursor.getString(nameCol) ?: ""
                        val mime = cursor.getString(mimeCol) ?: ""
                        val ext = displayName.substringAfterLast('.', "").lowercase()
                        if (!mime.startsWith("audio/") && ext !in supportedExt) continue

                        val uri = ContentUris.withAppendedId(
                            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                            id
                        )
                        val title = cursor.getString(titleCol)?.takeIf { it.isNotBlank() }
                            ?: displayName.substringBeforeLast('.').ifBlank { "Track $id" }
                        val artist = cursor.getString(artistCol)
                            ?.takeIf { it.isNotBlank() && it != "<unknown>" }
                            ?: "Local Audio"
                        val durationMs = cursor.getLong(durCol).coerceAtLeast(0L)
                        val sizeBytes = cursor.getLong(sizeCol).coerceAtLeast(0L)

                        results.put(JSONObject().apply {
                            put("uri", uri.toString())
                            put("title", title)
                            put("artist", artist)
                            put("durationMs", durationMs)
                            put("sizeBytes", sizeBytes)
                            put("mimeType", mime.ifBlank { "audio/mpeg" })
                            put("displayName", displayName)
                        })
                    }
                }
            }
            return results
        }

        fun extractMetadata(context: Context, uri: Uri, fallbackName: String): AudioMetadata {
            val retriever = MediaMetadataRetriever()
            return try {
                retriever.setDataSource(context, uri)
                val title = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)
                    ?.takeIf { it.isNotBlank() }
                    ?: fallbackName.substringBeforeLast('.')
                val artist = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)
                    ?.takeIf { it.isNotBlank() }
                    ?: "Local Audio"
                val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                    ?.toLongOrNull() ?: 0L
                val mime = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_MIMETYPE)
                    ?: context.contentResolver.getType(uri)
                    ?: "audio/mpeg"
                val artwork = retriever.embeddedPicture
                AudioMetadata(title, artist, durationMs, mime, artwork)
            } catch (_: Throwable) {
                AudioMetadata(
                    title = fallbackName.substringBeforeLast('.'),
                    artist = "Local Audio",
                    durationMs = 0L,
                    mimeType = "audio/mpeg",
                    artworkBytes = null
                )
            } finally {
                runCatching { retriever.release() }
            }
        }
    }

    private var extractor: MediaExtractor? = null
    private var codec: MediaCodec? = null
    private var inputDone = false
    private var outputDone = false

    var format: DecodedAudioFormat = DecodedAudioFormat(44100, 2, 0L)
        private set

    fun open(file: File, startPositionMs: Long = 0L): DecodedAudioFormat {
        close()
        val ext = MediaExtractor()
        ext.setDataSource(file.absolutePath)

        var trackIdx = -1
        var mediaFormat: MediaFormat? = null
        for (i in 0 until ext.trackCount) {
            val f = ext.getTrackFormat(i)
            val mime = f.getString(MediaFormat.KEY_MIME) ?: continue
            if (mime.startsWith("audio/")) {
                trackIdx = i
                mediaFormat = f
                break
            }
        }
        require(trackIdx >= 0 && mediaFormat != null) { "No audio track in ${file.name}" }

        ext.selectTrack(trackIdx)
        if (startPositionMs > 0L) {
            ext.seekTo(startPositionMs * 1000L, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
        }

        val mime = mediaFormat.getString(MediaFormat.KEY_MIME)!!
        val sr = mediaFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        val ch = mediaFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
        val durUs = if (mediaFormat.containsKey(MediaFormat.KEY_DURATION)) {
            mediaFormat.getLong(MediaFormat.KEY_DURATION)
        } else 0L

        val mc = MediaCodec.createDecoderByType(mime)
        mc.configure(mediaFormat, null, null, 0)
        mc.start()

        extractor = ext
        codec = mc
        inputDone = false
        outputDone = false
        format = DecodedAudioFormat(sr, ch, durUs)
        return format
    }

    fun seekTo(positionMs: Long) {
        val ext = extractor ?: return
        val mc = codec ?: return
        mc.flush()
        ext.seekTo((positionMs * 1000L).coerceAtLeast(0L), MediaExtractor.SEEK_TO_CLOSEST_SYNC)
        inputDone = false
        outputDone = false
    }

    fun readNextPcmChunk(timeoutUs: Long = 10_000L): Pair<ByteArray, Long>? {
        val ext = extractor ?: return null
        val mc = codec ?: return null
        val info = MediaCodec.BufferInfo()

        while (!outputDone) {
            if (!inputDone) {
                val idx = mc.dequeueInputBuffer(timeoutUs)
                if (idx >= 0) {
                    val buf: ByteBuffer? = mc.getInputBuffer(idx)
                    if (buf != null) {
                        val size = ext.readSampleData(buf, 0)
                        if (size < 0) {
                            mc.queueInputBuffer(idx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            mc.queueInputBuffer(idx, 0, size, ext.sampleTime, 0)
                            ext.advance()
                        }
                    }
                }
            }

            val outIdx = mc.dequeueOutputBuffer(info, timeoutUs)
            when {
                outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    val nf = mc.outputFormat
                    format = format.copy(
                        sampleRate = nf.getInteger(MediaFormat.KEY_SAMPLE_RATE),
                        channelCount = nf.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                    )
                }
                outIdx >= 0 -> {
                    val outBuf = mc.getOutputBuffer(outIdx)
                    val ptsUs = info.presentationTimeUs
                    val bytes = if (outBuf != null && info.size > 0) {
                        ByteArray(info.size).also { arr ->
                            outBuf.position(info.offset)
                            outBuf.limit(info.offset + info.size)
                            outBuf.order(ByteOrder.LITTLE_ENDIAN)
                            outBuf.get(arr)
                        }
                    } else ByteArray(0)
                    mc.releaseOutputBuffer(outIdx, false)
                    if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                        outputDone = true
                    }
                    if (bytes.isNotEmpty()) return bytes to ptsUs
                }
                outIdx == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                    if (!inputDone) return ByteArray(0) to -1L
                }
            }
        }
        return null
    }

    fun close() {
        runCatching { codec?.stop() }
        runCatching { codec?.release() }
        runCatching { extractor?.release() }
        codec = null
        extractor = null
        inputDone = true
        outputDone = true
    }
}

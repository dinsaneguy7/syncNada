package com.syncnada.app.audio

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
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

/**
 * Decodes local audio files (MP3, AAC, M4A, WAV, FLAC, OGG) into 16-bit PCM frames
 * using Android's native MediaExtractor + MediaCodec.
 */
class AudioDecoder {

    companion object {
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

        fun extractMetadataFromFile(file: File, fallbackName: String): AudioMetadata {
            val retriever = MediaMetadataRetriever()
            return try {
                retriever.setDataSource(file.absolutePath)
                val title = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)
                    ?.takeIf { it.isNotBlank() }
                    ?: fallbackName.substringBeforeLast('.')
                val artist = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)
                    ?.takeIf { it.isNotBlank() }
                    ?: "Local Audio"
                val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                    ?.toLongOrNull() ?: 0L
                val mime = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_MIMETYPE)
                    ?: "audio/mpeg"
                val artwork = retriever.embeddedPicture
                AudioMetadata(title, artist, durationMs, mime, artwork)
            } catch (_: Throwable) {
                AudioMetadata(fallbackName.substringBeforeLast('.'), "Local Audio", 0L, "audio/mpeg", null)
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

        var audioTrackIndex = -1
        var mediaFormat: MediaFormat? = null
        for (i in 0 until ext.trackCount) {
            val f = ext.getTrackFormat(i)
            val mime = f.getString(MediaFormat.KEY_MIME) ?: continue
            if (mime.startsWith("audio/")) {
                audioTrackIndex = i
                mediaFormat = f
                break
            }
        }
        require(audioTrackIndex >= 0 && mediaFormat != null) {
            "No audio track found in ${file.name}"
        }

        ext.selectTrack(audioTrackIndex)
        if (startPositionMs > 0L) {
            ext.seekTo(startPositionMs * 1000L, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
        }

        val mime = mediaFormat.getString(MediaFormat.KEY_MIME)!!
        val sampleRate = mediaFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        val channels = mediaFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
        val durationUs = if (mediaFormat.containsKey(MediaFormat.KEY_DURATION)) {
            mediaFormat.getLong(MediaFormat.KEY_DURATION)
        } else {
            0L
        }

        val mc = MediaCodec.createDecoderByType(mime)
        mc.configure(mediaFormat, null, null, 0)
        mc.start()

        extractor = ext
        codec = mc
        inputDone = false
        outputDone = false
        format = DecodedAudioFormat(sampleRate, channels, durationUs)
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

    /**
     * Reads next decoded 16-bit PCM chunk along with its presentation timestamp in microseconds.
     * Returns null when end-of-stream is reached.
     */
    fun readNextPcmChunk(timeoutUs: Long = 10_000L): Pair<ByteArray, Long>? {
        val ext = extractor ?: return null
        val mc = codec ?: return null
        val bufferInfo = MediaCodec.BufferInfo()

        while (!outputDone) {
            if (!inputDone) {
                val inputIndex = mc.dequeueInputBuffer(timeoutUs)
                if (inputIndex >= 0) {
                    val inputBuffer: ByteBuffer? = mc.getInputBuffer(inputIndex)
                    if (inputBuffer != null) {
                        val sampleSize = ext.readSampleData(inputBuffer, 0)
                        if (sampleSize < 0) {
                            mc.queueInputBuffer(
                                inputIndex,
                                0,
                                0,
                                0L,
                                MediaCodec.BUFFER_FLAG_END_OF_STREAM
                            )
                            inputDone = true
                        } else {
                            val ptsUs = ext.sampleTime
                            mc.queueInputBuffer(inputIndex, 0, sampleSize, ptsUs, 0)
                            ext.advance()
                        }
                    }
                }
            }

            val outputIndex = mc.dequeueOutputBuffer(bufferInfo, timeoutUs)
            when {
                outputIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    val newFormat = mc.outputFormat
                    val sr = newFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    val ch = newFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                    format = format.copy(sampleRate = sr, channelCount = ch)
                }
                outputIndex >= 0 -> {
                    val outBuf = mc.getOutputBuffer(outputIndex)
                    val ptsUs = bufferInfo.presentationTimeUs
                    val bytes = if (outBuf != null && bufferInfo.size > 0) {
                        val arr = ByteArray(bufferInfo.size)
                        outBuf.position(bufferInfo.offset)
                        outBuf.limit(bufferInfo.offset + bufferInfo.size)
                        outBuf.order(ByteOrder.LITTLE_ENDIAN)
                        outBuf.get(arr)
                        arr
                    } else {
                        ByteArray(0)
                    }
                    mc.releaseOutputBuffer(outputIndex, false)
                    if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                        outputDone = true
                    }
                    if (bytes.isNotEmpty()) {
                        return bytes to ptsUs
                    }
                }
                outputIndex == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                    if (inputDone) {
                        // Continue draining briefly
                    } else {
                        return ByteArray(0) to -1L
                    }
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

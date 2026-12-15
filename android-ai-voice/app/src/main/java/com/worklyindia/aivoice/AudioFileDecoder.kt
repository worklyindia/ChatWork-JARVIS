package com.worklyindia.aivoice

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import java.nio.ByteOrder
import kotlin.math.roundToInt

/** Decodes a selected audio document to mono Float32 PCM at 16 kHz without network access. */
object AudioFileDecoder {
    private const val TARGET_RATE = OfflineSpeechRecognizer.SAMPLE_RATE
    /**
     * Compatibility collector. Prefer decodeChunks() for long recordings so the
     * app never retains the complete PCM recording in memory.
     */
    fun decode(context: Context, uri: Uri, onProgress: (Int) -> Unit = {}): FloatArray {
        val collected = ArrayList<FloatArray>()
        var count = 0
        decodeChunks(context, uri, onProgress) { chunk ->
            collected.add(chunk)
            count += chunk.size
        }
        val result = FloatArray(count)
        var offset = 0
        collected.forEach { it.copyInto(result, offset); offset += it.size; it.fill(0f) }
        return result
    }

    /**
     * Decode to bounded 29-second mono/16k chunks and deliver each immediately.
     * Duration is not capped here; memory use is bounded by decoder buffers plus one chunk.
     */
    fun decodeChunks(
        context: Context,
        uri: Uri,
        onProgress: (Int) -> Unit = {},
        onChunk: (FloatArray) -> Unit
    ): Long {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(context, uri, null)
            var track = -1
            var format: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val candidate = extractor.getTrackFormat(i)
                val mime = candidate.getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("audio/")) { track = i; format = candidate; break }
            }
            check(track >= 0 && format != null) { "This file does not contain a supported audio track." }
            val sourceFormat = format!!
            val durationUs = if (sourceFormat.containsKey(MediaFormat.KEY_DURATION)) sourceFormat.getLong(MediaFormat.KEY_DURATION) else 0L
            extractor.selectTrack(track)
            val mime = sourceFormat.getString(MediaFormat.KEY_MIME)!!
            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(sourceFormat, null, null, 0)
            codec.start()

            var lastPercent = -1
            val output = FloatSamples(onChunk)
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            var sourceRate = sourceFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var channels = sourceFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            var pcmEncoding = android.media.AudioFormat.ENCODING_PCM_16BIT

            while (!outputDone) {
                if (!inputDone) {
                    val inputIndex = codec.dequeueInputBuffer(10_000)
                    if (inputIndex >= 0) {
                        val input = codec.getInputBuffer(inputIndex)!!
                        val size = extractor.readSampleData(input, 0)
                        if (durationUs > 0L) {
                            val percent = ((extractor.sampleTime.coerceAtLeast(0L) * 100L) / durationUs).toInt().coerceIn(0, 99)
                            if (percent != lastPercent) { lastPercent = percent; onProgress(percent) }
                        }
                        if (size < 0) {
                            codec.queueInputBuffer(inputIndex, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            codec.queueInputBuffer(inputIndex, 0, size, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }

                when (val outputIndex = codec.dequeueOutputBuffer(info, 10_000)) {
                    MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val outFormat = codec.outputFormat
                        sourceRate = outFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        channels = outFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        if (outFormat.containsKey(MediaFormat.KEY_PCM_ENCODING)) pcmEncoding = outFormat.getInteger(MediaFormat.KEY_PCM_ENCODING)
                    }
                    MediaCodec.INFO_TRY_AGAIN_LATER -> Unit
                    else -> if (outputIndex >= 0) {
                        val buffer = codec.getOutputBuffer(outputIndex)
                        if (buffer != null && info.size > 0) {
                            buffer.position(info.offset)
                            buffer.limit(info.offset + info.size)
                            val samples = decodePcm(buffer.slice().order(ByteOrder.LITTLE_ENDIAN), pcmEncoding, channels)
                            output.appendResampledMono(samples, sourceRate)
                        }
                        outputDone = (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                        codec.releaseOutputBuffer(outputIndex, false)
                    }
                }
            }
            onProgress(100)
            return output.finish()
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            extractor.release()
        }
    }

    private fun decodePcm(buffer: java.nio.ByteBuffer, encoding: Int, channels: Int): FloatArray {
        val bytesPerSample = if (encoding == android.media.AudioFormat.ENCODING_PCM_FLOAT) 4 else 2
        require(channels in 1..8) { "The selected audio has an unsupported channel layout." }
        require(encoding == android.media.AudioFormat.ENCODING_PCM_16BIT || encoding == android.media.AudioFormat.ENCODING_PCM_FLOAT) {
            "The selected audio decoder returned an unsupported PCM format."
        }
        val frames = buffer.remaining() / (bytesPerSample * channels)
        val mono = FloatArray(frames)
        for (frame in 0 until frames) {
            var sum = 0f
            for (channel in 0 until channels) {
                sum += if (encoding == android.media.AudioFormat.ENCODING_PCM_FLOAT) buffer.float
                else buffer.short / 32768f
            }
            mono[frame] = (sum / channels).coerceIn(-1f, 1f)
        }
        return mono
    }

    /**
     * Stateful linear resampler. MediaCodec returns many small output buffers;
     * resampling each buffer from sample zero resets the phase and corrupts
     * continuity at every codec-buffer boundary.
     */
    private class FloatSamples(private val onChunk: (FloatArray) -> Unit) {
        private var data = FloatArray(16_384)
        private var size = 0
        private var emittedSamples = 0L
        private var inputFrames = 0L
        private var nextSourcePosition = 0.0
        private var previousSample: Float? = null
        private var sourceRate: Int? = null

        fun appendResampledMono(input: FloatArray, inputRate: Int) {
            if (input.isEmpty() || inputRate <= 0) return
            val knownRate = sourceRate
            require(knownRate == null || knownRate == inputRate) {
                "Audio sample rate changed unexpectedly while decoding."
            }
            sourceRate = inputRate
            val chunkStart = inputFrames
            val chunkEnd = chunkStart + input.size
            val step = inputRate.toDouble() / TARGET_RATE
            while (nextSourcePosition + 1.0 < chunkEnd.toDouble()) {
                val leftIndex = nextSourcePosition.toLong()
                val rightIndex = leftIndex + 1L
                val left = sampleAt(input, chunkStart, leftIndex)
                val right = sampleAt(input, chunkStart, rightIndex)
                val fraction = (nextSourcePosition - leftIndex).toFloat()
                append(left * (1f - fraction) + right * fraction)
                nextSourcePosition += step
            }
            inputFrames = chunkEnd
            previousSample = input.last()
            if (size >= CHUNK_SAMPLES) emitChunk()
        }

        private fun sampleAt(input: FloatArray, chunkStart: Long, absoluteIndex: Long): Float {
            val localIndex = absoluteIndex - chunkStart
            return if (localIndex >= 0L && localIndex < input.size.toLong()) {
                input[localIndex.toInt()]
            } else if (localIndex == -1L) {
                previousSample ?: input.first()
            } else {
                error("Audio resampler lost sample continuity.")
            }
        }

        private fun append(value: Float) {
            ensure(size + 1)
            data[size++] = value.coerceIn(-1f, 1f)
        }

        private fun ensure(required: Int) {
            if (required > data.size) data = data.copyOf(maxOf(required, data.size + data.size / 4))
        }

        private fun emitChunk() {
            if (size == 0) return
            val chunk = data.copyOf(size)
            emittedSamples += size
            size = 0
            onChunk(chunk)
            chunk.fill(0f)
        }

        fun finish(): Long {
            val last = previousSample
            if (last != null && nextSourcePosition < inputFrames.toDouble()) append(last)
            emitChunk()
            return emittedSamples
        }

        companion object {
            private const val CHUNK_SECONDS = 29
            private const val CHUNK_SAMPLES = TARGET_RATE * CHUNK_SECONDS
        }
    }
}

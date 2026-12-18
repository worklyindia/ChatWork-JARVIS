package com.worklyindia.aivoice

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Decodes a video's audio track to the 16 kHz mono PCM WAV format expected by
 * the on-device Whisper engine. Work is blocking and must run on Dispatchers.IO.
 */
internal object AwkAudioTranscoder {
    fun videoAudioToWhisperWav(
        context: Context,
        uri: Uri,
        startMs: Long,
        endMs: Long,
        output: File
    ) {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        val wav = RandomAccessFile(output, "rw")
        try {
            extractor.setDataSource(context, uri, null)
            var audioTrack = -1
            var sourceFormat: MediaFormat? = null
            for (index in 0 until extractor.trackCount) {
                val candidate = extractor.getTrackFormat(index)
                val mime = candidate.getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("audio/")) {
                    audioTrack = index
                    sourceFormat = candidate
                    break
                }
            }
            check(audioTrack >= 0 && sourceFormat != null) { "Selected video has no audio track." }
            val format = sourceFormat!!
            val mime = format.getString(MediaFormat.KEY_MIME)!!
            val decoder = MediaCodec.createDecoderByType(mime)
            codec = decoder
            extractor.selectTrack(audioTrack)
            val startUs = startMs.coerceAtLeast(0L) * 1000L
            val endUs = endMs.coerceAtLeast(startMs + 1L) * 1000L
            extractor.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            decoder.configure(format, null, null, 0)
            decoder.start()

            wav.setLength(0)
            wav.write(ByteArray(44))
            var inputEnded = false
            var outputEnded = false
            var sampleRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            var pcmEncoding = AudioFormat.ENCODING_PCM_16BIT
            var resampleAccumulator = 0L
            var dataBytes = 0L

            while (!outputEnded) {
                if (!inputEnded) {
                    val inputIndex = decoder.dequeueInputBuffer(10_000)
                    if (inputIndex >= 0) {
                        val inputBuffer = decoder.getInputBuffer(inputIndex)!!
                        inputBuffer.clear()
                        val sampleTime = extractor.sampleTime
                        if (sampleTime < 0L || sampleTime > endUs) {
                            decoder.queueInputBuffer(inputIndex, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputEnded = true
                        } else {
                            val size = extractor.readSampleData(inputBuffer, 0)
                            if (size < 0) {
                                decoder.queueInputBuffer(inputIndex, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputEnded = true
                            } else {
                                decoder.queueInputBuffer(inputIndex, 0, size, sampleTime, extractor.sampleFlags)
                                extractor.advance()
                            }
                        }
                    }
                }

                val info = MediaCodec.BufferInfo()
                val outputIndex = decoder.dequeueOutputBuffer(info, 10_000)
                when {
                    outputIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val decodedFormat = decoder.outputFormat
                        sampleRate = decodedFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        channels = decodedFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        pcmEncoding = if (decodedFormat.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
                            decodedFormat.getInteger(MediaFormat.KEY_PCM_ENCODING)
                        } else AudioFormat.ENCODING_PCM_16BIT
                        require(pcmEncoding == AudioFormat.ENCODING_PCM_16BIT || pcmEncoding == AudioFormat.ENCODING_PCM_FLOAT) {
                            "Unsupported decoded PCM format: $pcmEncoding"
                        }
                    }
                    outputIndex >= 0 -> {
                        if (info.size > 0 && info.presentationTimeUs <= endUs && info.presentationTimeUs + 1_000_000L >= startUs) {
                            val buffer = decoder.getOutputBuffer(outputIndex)!!.duplicate().order(ByteOrder.LITTLE_ENDIAN)
                            buffer.position(info.offset)
                            buffer.limit(info.offset + info.size)
                            val bytesPerSample = if (pcmEncoding == AudioFormat.ENCODING_PCM_FLOAT) 4 else 2
                            val frameBytes = channels * bytesPerSample
                            val leadingFrames = if (info.presentationTimeUs < startUs) {
                                (((startUs - info.presentationTimeUs) * sampleRate) / 1_000_000L).toInt().coerceAtLeast(0)
                            } else 0
                            var frame = 0
                            while (buffer.remaining() >= frameBytes) {
                                var mono = 0f
                                for (channel in 0 until channels) {
                                    val value = if (pcmEncoding == AudioFormat.ENCODING_PCM_FLOAT) {
                                        buffer.float
                                    } else {
                                        buffer.short / 32768f
                                    }
                                    mono += value
                                }
                                mono = (mono / channels).coerceIn(-1f, 1f)
                                if (frame++ >= leadingFrames) {
                                    resampleAccumulator += 16_000L
                                    while (resampleAccumulator >= sampleRate) {
                                        val pcm = (mono * 32767f).toInt().coerceIn(-32768, 32767)
                                        wav.write(pcm and 0xff)
                                        wav.write((pcm shr 8) and 0xff)
                                        dataBytes += 2
                                        resampleAccumulator -= sampleRate.toLong()
                                    }
                                }
                            }
                        }
                        outputEnded = (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                        decoder.releaseOutputBuffer(outputIndex, false)
                    }
                }
            }

            check(dataBytes > 0L) { "No decodable audio was found in the selected clip range." }
            wav.seek(0)
            wav.write("RIFF".toByteArray(Charsets.US_ASCII))
            writeLe32(wav, 36L + dataBytes)
            wav.write("WAVEfmt ".toByteArray(Charsets.US_ASCII))
            writeLe32(wav, 16)
            writeLe16(wav, 1)
            writeLe16(wav, 1)
            writeLe32(wav, 16_000)
            writeLe32(wav, 32_000)
            writeLe16(wav, 2)
            writeLe16(wav, 16)
            wav.write("data".toByteArray(Charsets.US_ASCII))
            writeLe32(wav, dataBytes)
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { extractor.release() }
            runCatching { wav.close() }
        }
    }

    private fun writeLe16(file: RandomAccessFile, value: Int) {
        file.write(value and 0xff)
        file.write((value shr 8) and 0xff)
    }

    private fun writeLe32(file: RandomAccessFile, value: Long) {
        repeat(4) { shift -> file.write(((value shr (8 * shift)) and 0xff).toInt()) }
    }

    private fun writeLe32(file: RandomAccessFile, value: Int) = writeLe32(file, value.toLong())
}

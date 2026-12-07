package com.worklyindia.aivoice

import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineMoonshineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import java.io.File
import kotlin.math.abs

/**
 * Shruti Android runtime adapter using Udgam Labs' official sherpa-onnx Moonshine pack.
 * Each pack detects its language, English and code-switched speech. Create off the UI thread.
 */
class ShrutiEngine(modelDirectory: File, threads: Int = 2) : AutoCloseable {
    private val recognizer = OfflineRecognizer(
        assetManager = null,
        config = OfflineRecognizerConfig(
            modelConfig = OfflineModelConfig(
                moonshine = OfflineMoonshineModelConfig(
                    preprocessor = File(modelDirectory, "preprocess.onnx").absolutePath,
                    encoder = File(modelDirectory, "encode.onnx").absolutePath,
                    uncachedDecoder = File(modelDirectory, "uncached_decode.onnx").absolutePath,
                    cachedDecoder = File(modelDirectory, "cached_decode.onnx").absolutePath
                ),
                tokens = File(modelDirectory, "tokens.txt").absolutePath,
                numThreads = threads
            )
        )
    )

    /** One recognition pass; audio must be mono Float32 PCM at 16 kHz and no longer than 30 seconds. */
    fun decode(samples16k: FloatArray): String {
        if (samples16k.isEmpty() || samples16k.all { abs(it) < 1e-4f }) return ""
        require(samples16k.size <= MAX_CHUNK_SECONDS * SAMPLE_RATE) {
            "Split Shruti audio into 30-second or shorter pieces."
        }
        val stream = recognizer.createStream()
        try {
            stream.acceptWaveform(samples16k, SAMPLE_RATE.toFloat())
            recognizer.decode(stream)
            return recognizer.getResult(stream).text.trim()
        } finally {
            stream.release()
        }
    }

    /** Any-length transcription. 25-second windows avoid the Moonshine pack's long-input repetition issue. */
    fun transcribeLong(samples16k: FloatArray, onChunk: (text: String, index: Int, total: Int) -> Unit) {
        val chunkSamples = CHUNK_SECONDS * SAMPLE_RATE
        val total = (samples16k.size + chunkSamples - 1) / chunkSamples
        for (index in 0 until total) {
            val start = index * chunkSamples
            val end = minOf(start + chunkSamples, samples16k.size)
            val text = decode(samples16k.copyOfRange(start, end))
            if (text.isNotBlank()) onChunk(text, index + 1, total)
        }
    }

    override fun close() = recognizer.release()

    companion object {
        const val SAMPLE_RATE = 16_000
        private const val CHUNK_SECONDS = 25
        private const val MAX_CHUNK_SECONDS = 30
    }
}

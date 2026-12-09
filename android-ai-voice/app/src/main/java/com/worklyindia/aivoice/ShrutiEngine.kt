package com.worklyindia.aivoice

import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineMoonshineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import java.io.File
import kotlin.math.abs

/**
 * Shruti Android runtime adapter using Udgam Labs' official sherpa-onnx Moonshine pack.
 * Audio input is mono Float32 PCM at 16 kHz. This is an offline recognizer, not a streaming decoder.
 */
class ShrutiEngine(modelDirectory: File, threads: Int = 2) : AutoCloseable {
    private val preprocessor = File(modelDirectory, "preprocess.onnx")
    private val encoder = File(modelDirectory, "encode.onnx")
    private val uncachedDecoder = File(modelDirectory, "uncached_decode.onnx")
    private val cachedDecoder = File(modelDirectory, "cached_decode.onnx")
    private val tokens = File(modelDirectory, "tokens.txt")

    init {
        listOf(preprocessor, encoder, uncachedDecoder, cachedDecoder, tokens).forEach { file ->
            require(file.isFile && file.length() > 0L) {
                "Shruti model file is missing or empty: ${file.name}. Re-download the Shruti language pack."
            }
        }
    }

    private val recognizer = OfflineRecognizer(
        assetManager = null,
        config = OfflineRecognizerConfig(
            modelConfig = OfflineModelConfig(
                moonshine = OfflineMoonshineModelConfig(
                    preprocessor = preprocessor.absolutePath,
                    encoder = encoder.absolutePath,
                    uncachedDecoder = uncachedDecoder.absolutePath,
                    cachedDecoder = cachedDecoder.absolutePath
                ),
                tokens = tokens.absolutePath,
                numThreads = threads.coerceIn(1, 4),
                provider = "cpu"
            )
        )
    )

    /** One recognition pass; audio must be mono Float32 PCM at 16 kHz and no longer than 30 seconds. */
    fun decode(samples16k: FloatArray): String {
        if (samples16k.isEmpty() || samples16k.all { !it.isFinite() || abs(it) < 1e-4f }) return ""
        require(samples16k.size <= MAX_CHUNK_SECONDS * SAMPLE_RATE) {
            "Shruti accepts audio chunks up to 30 seconds."
        }
        val stream = recognizer.createStream()
        try {
            stream.acceptWaveform(samples16k, SAMPLE_RATE)
            recognizer.decode(stream)
            return recognizer.getResult(stream).text.trim()
        } finally {
            stream.release()
        }
    }

    /**
     * Long recordings are split into 25-second windows with a 1-second overlap.
     * The overlap reduces word loss at boundaries; duplicate leading words are removed.
     */
    fun transcribeLong(samples16k: FloatArray, onChunk: (text: String, index: Int, total: Int) -> Unit) {
        if (samples16k.isEmpty()) return
        val chunkSamples = CHUNK_SECONDS * SAMPLE_RATE
        val strideSamples = chunkSamples - OVERLAP_SECONDS * SAMPLE_RATE
        val total = ((maxOf(0, samples16k.size - chunkSamples) + strideSamples - 1) / strideSamples) + 1
        var previousText = ""
        var start = 0
        for (index in 0 until total) {
            val end = minOf(start + chunkSamples, samples16k.size)
            val decoded = decode(samples16k.copyOfRange(start, end))
            val text = if (index == 0) decoded else removeLeadingOverlap(previousText, decoded)
            if (text.isNotBlank()) onChunk(text, index + 1, total)
            previousText = decoded
            if (end == samples16k.size) break
            start = end - OVERLAP_SECONDS * SAMPLE_RATE
        }
    }

    override fun close() = recognizer.release()

    private fun removeLeadingOverlap(previous: String, next: String): String {
        val left = previous.trim().split(Regex("\\s+")).filter(String::isNotBlank)
        val right = next.trim().split(Regex("\\s+")).filter(String::isNotBlank)
        val maxMatch = minOf(8, left.size, right.size)
        for (count in maxMatch downTo 1) {
            var matches = true
            for (i in 0 until count) {
                if (!left[left.size - count + i].equals(right[i], ignoreCase = true)) {
                    matches = false
                    break
                }
            }
            if (matches) return right.drop(count).joinToString(" ")
        }
        return next
    }

    companion object {
        const val SAMPLE_RATE = 16_000
        private const val CHUNK_SECONDS = 25
        private const val OVERLAP_SECONDS = 1
        private const val MAX_CHUNK_SECONDS = 30
    }
}

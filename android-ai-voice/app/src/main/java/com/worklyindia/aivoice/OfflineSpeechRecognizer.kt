package com.worklyindia.aivoice

import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineMoonshineModelConfig
import com.k2fsa.sherpa.onnx.OfflineNemoEncDecCtcModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import java.io.File

/**
 * File-backed offline ASR adapters.
 *
 * Audio must be mono Float32 PCM at 16 kHz. Call from a worker thread:
 * model loading and decoding are CPU-intensive.
 */
class OfflineSpeechRecognizer private constructor(
    private val recognizer: OfflineRecognizer,
    private val onClose: () -> Unit = {}
) : AutoCloseable {
    @Volatile private var closed = false

    fun transcribe(samples16kMono: FloatArray, onProgress: (Int, Int, String) -> Unit = { _, _, _ -> }): String {
        require(samples16kMono.isNotEmpty()) { "No audio samples were supplied." }
        // Decode long recordings in bounded windows to limit native working memory.
        // A short overlap protects words that cross a segment boundary.
        val windowSamples = MAX_WINDOW_SECONDS * SAMPLE_RATE
        if (samples16kMono.size <= windowSamples) {
            val result = transcribeWindow(samples16kMono)
            onProgress(1, 1, result)
            return result
        }
        val overlapSamples = OVERLAP_SECONDS * SAMPLE_RATE
        val total = ((samples16kMono.size - overlapSamples + windowSamples - 1) / (windowSamples - overlapSamples)).coerceAtLeast(1)
        val segments = ArrayList<String>()
        var start = 0
        var completed = 0
        while (start < samples16kMono.size) {
            val end = minOf(samples16kMono.size, start + windowSamples)
            val part = samples16kMono.copyOfRange(start, end)
            val recognized = try { transcribeWindow(part) } finally { part.fill(0f) }
            if (recognized.isNotBlank()) {
                segments.add(if (segments.isEmpty()) recognized else removeOverlap(segments.last(), recognized))
            }
            completed++
            onProgress(completed, total, segments.joinToString(" ").replace(Regex("\\s+"), " ").trim())
            if (end == samples16kMono.size) break
            start = end - overlapSamples
        }
        return segments.filter { it.isNotBlank() }.joinToString(" ").replace(Regex("\\s+"), " ").trim()
    }

    private fun transcribeWindow(samples: FloatArray): String {
        val stream = recognizer.createStream()
        return try {
            stream.acceptWaveform(samples, SAMPLE_RATE)
            recognizer.decode(stream)
            recognizer.getResult(stream).text.trim()
        } finally {
            stream.release()
        }
    }

    private fun removeOverlap(previous: String, next: String): String {
        val left = previous.trim().split(Regex("\\s+"))
        val right = next.trim().split(Regex("\\s+"))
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

    @Synchronized
    override fun close() {
        if (closed) return
        closed = true
        try { recognizer.release() } finally { onClose() }
    }

    companion object {
        const val SAMPLE_RATE = 16_000
        private const val MAX_WINDOW_SECONDS = 30
        private const val OVERLAP_SECONDS = 1

        /**
         * AI4Bharat IndicConformer CTC INT8 export. Use the matching per-language
         * model (hi or gu) and the repository's shared tokens.txt.
         */
        fun indicConformer(
            modelFile: File,
            tokensFile: File,
            onClose: () -> Unit = {}
        ): OfflineSpeechRecognizer {
            requireModel(modelFile)
            requireModel(tokensFile)
            val config = OfflineRecognizerConfig(
                featConfig = FeatureConfig(sampleRate = SAMPLE_RATE, featureDim = 80),
                modelConfig = OfflineModelConfig(
                    nemo = OfflineNemoEncDecCtcModelConfig(model = modelFile.absolutePath),
                    tokens = tokensFile.absolutePath,
                    numThreads = inferenceThreads(),
                    provider = "cpu"
                )
            )
            return OfflineSpeechRecognizer(OfflineRecognizer(config = config), onClose)
        }

        /**
         * Shruti's Android sherpa-onnx Moonshine pack. One pack per Indian
         * language; it also recognizes English and code-switched speech.
         */
        fun shruti(modelDirectory: File): OfflineSpeechRecognizer {
            val preprocessor = File(modelDirectory, "preprocess.onnx")
            val encoder = File(modelDirectory, "encode.onnx")
            val uncached = File(modelDirectory, "uncached_decode.onnx")
            val cached = File(modelDirectory, "cached_decode.onnx")
            val tokens = File(modelDirectory, "tokens.txt")
            listOf(preprocessor, encoder, uncached, cached, tokens).forEach(::requireModel)

            val config = OfflineRecognizerConfig(
                featConfig = FeatureConfig(sampleRate = SAMPLE_RATE, featureDim = 80),
                modelConfig = OfflineModelConfig(
                    moonshine = OfflineMoonshineModelConfig(
                        preprocessor = preprocessor.absolutePath,
                        encoder = encoder.absolutePath,
                        uncachedDecoder = uncached.absolutePath,
                        cachedDecoder = cached.absolutePath
                    ),
                    tokens = tokens.absolutePath,
                    numThreads = inferenceThreads(),
                    provider = "cpu"
                )
            )
            return OfflineSpeechRecognizer(OfflineRecognizer(config = config))
        }

        private fun inferenceThreads(): Int = Runtime.getRuntime().availableProcessors().coerceIn(2, 4)

        private fun requireModel(file: File) {
            require(file.isFile && file.length() > 0L) {
                "Required offline speech model file is missing: ${file.name}"
            }
        }
    }
}

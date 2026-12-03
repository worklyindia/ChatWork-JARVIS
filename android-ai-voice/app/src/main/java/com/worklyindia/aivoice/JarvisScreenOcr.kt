package com.worklyindia.aivoice

import android.content.Context
import android.graphics.Bitmap
import android.os.Looper
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.devanagari.DevanagariTextRecognizerOptions
import com.google.mlkit.vision.text.latin.TextRecognizerOptions

/**
 * Local screenshot OCR dispatcher for Gujarati, Hindi/Devanagari, Latin, and
 * mixed-script screens. Must be called off the main thread.
 */
object JarvisScreenOcr {
    enum class Language { AUTO_MIXED, GUJARATI, HINDI, LATIN }

    fun recognize(context: Context, bitmap: Bitmap, language: Language): String? {
        require(Looper.myLooper() != Looper.getMainLooper()) {
            "Screen OCR must run on a background thread."
        }
        if (bitmap.isRecycled || bitmap.width <= 0 || bitmap.height <= 0) return null
        if (!JarvisRuntimeArbiter.acquireOcr(context)) return null
        return try {
            when (language) {
                Language.GUJARATI -> runPipeline(context, bitmap, listOf(JarvisAdvancedCorePolicy.OcrEngine.GUJARATI, JarvisAdvancedCorePolicy.OcrEngine.LATIN))
                Language.HINDI -> runPipeline(context, bitmap, listOf(JarvisAdvancedCorePolicy.OcrEngine.DEVANAGARI, JarvisAdvancedCorePolicy.OcrEngine.LATIN))
                Language.LATIN -> runPipeline(context, bitmap, listOf(JarvisAdvancedCorePolicy.OcrEngine.LATIN))
                Language.AUTO_MIXED -> runPipeline(context, bitmap, JarvisAdvancedCorePolicy.visualPipeline(null))
            }?.take(MAX_OUTPUT_CHARS)
        } finally {
            JarvisRuntimeArbiter.releaseOcr()
        }
    }

    /**
     * Runs the Gujarati model and both ML Kit script recognizers sequentially
     * to avoid holding multiple recognizer pipelines and large intermediate
     * buffers simultaneously on memory-constrained Android devices.
     */
    private fun runPipeline(
        context: Context,
        bitmap: Bitmap,
        engines: List<JarvisAdvancedCorePolicy.OcrEngine>
    ): String? {
        val parts = ArrayList<String>(engines.size)
        // Keep one OCR model active at a time on memory-constrained phones.
        for (engine in engines) {
            val text = when (engine) {
                JarvisAdvancedCorePolicy.OcrEngine.GUJARATI -> JarvisGujaratiOcr.recognize(context, bitmap)
                JarvisAdvancedCorePolicy.OcrEngine.DEVANAGARI -> recognizeWithMlKit(bitmap, devanagari = true)
                JarvisAdvancedCorePolicy.OcrEngine.LATIN -> recognizeWithMlKit(bitmap, devanagari = false)
            } ?: continue
            parts += text
        }
        val seen = HashSet<String>()
        val merged = parts.mapNotNull { raw ->
            val text = raw.replace(Regex("\\s+"), " ").trim()
            val key = text.lowercase().replace(Regex("[^\\p{L}\\p{N}]"), "")
            text.takeIf { it.isNotBlank() && key.isNotBlank() && seen.add(key) }
        }.joinToString("\n")
        return merged.takeIf { it.isNotBlank() }
    }

    private fun recognizeWithMlKit(bitmap: Bitmap, devanagari: Boolean): String? {
        val recognizer: TextRecognizer = if (devanagari) {
            TextRecognition.getClient(DevanagariTextRecognizerOptions.Builder().build())
        } else {
            TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        }
        return try {
            val image = InputImage.fromBitmap(bitmap, 0)
            Tasks.await(recognizer.process(image), OCR_TIMEOUT_SECONDS, java.util.concurrent.TimeUnit.SECONDS)
                .text
                .replace(Regex("\\s+"), " ")
                .trim()
                .takeIf { it.isNotBlank() }
        } catch (_: Exception) {
            null
        } finally {
            recognizer.close()
        }
    }

    private const val MAX_OUTPUT_CHARS = 10_000
    private const val OCR_TIMEOUT_SECONDS = 12L
}

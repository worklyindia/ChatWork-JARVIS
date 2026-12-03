package com.worklyindia.aivoice

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import java.util.Locale

/**
 * Bounded, on-device video-frame OCR sampler.
 *
 * The caller supplies the same local OCR dispatcher used for screenshots, so
 * Gujarati/Devanagari/Latin language policy remains centralized. Frames and
 * extracted text stay in-process; this class performs no network requests.
 */
class JarvisVideoFrameOcr(
    private val recognizeFrame: (Bitmap) -> String?,
    private val maxFrames: Int = DEFAULT_MAX_FRAMES,
    private val maxDurationMs: Long = DEFAULT_MAX_DURATION_MS,
    private val maxTextChars: Int = 12_000
) {
    data class FrameText(val timestampMs: Long, val text: String)

    init {
        require(maxFrames in 1..12)
        require(maxDurationMs in 1_000L..10 * 60 * 1000L)
        require(maxTextChars in 256..24_000)
    }

    fun extract(context: Context, videoUri: Uri): List<FrameText> {
        val retriever = MediaMetadataRetriever()
        val results = ArrayList<FrameText>()
        val seen = HashSet<String>()
        var totalChars = 0
        try {
            retriever.setDataSource(context.applicationContext, videoUri)
            val duration = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull() ?: return emptyList()
            if (duration <= 0L || duration > maxDurationMs) return emptyList()

            val sampleCount = minOf(maxFrames, maxOf(1, (duration / SAMPLE_INTERVAL_MS).toInt() + 1))
            for (index in 0 until sampleCount) {
                val timestamp = if (sampleCount == 1) 0L
                    else (duration - 1L) * index / (sampleCount - 1)
                val bitmap = retriever.getFrameAtTime(
                    timestamp * 1_000L,
                    MediaMetadataRetriever.OPTION_CLOSEST_SYNC
                ) ?: continue
                val recognized = try {
                    recognizeFrame(bitmap).orEmpty()
                } catch (_: Exception) {
                    ""
                } finally {
                    bitmap.recycle()
                }
                val normalized = normalize(recognized)
                if (normalized.isBlank() || !seen.add(normalized)) continue
                val remaining = maxTextChars - totalChars
                if (remaining <= 0) break
                val bounded = recognized.trim().take(remaining)
                if (bounded.isNotBlank()) {
                    results += FrameText(timestamp, bounded)
                    totalChars += bounded.length
                }
                if (totalChars >= maxTextChars) break
            }
        } catch (_: SecurityException) {
            return emptyList()
        } catch (_: IllegalArgumentException) {
            return emptyList()
        } catch (_: RuntimeException) {
            return emptyList()
        } finally {
            runCatching { retriever.release() }
        }
        return results
    }

    private fun normalize(value: String): String = value
        .lowercase(Locale.ROOT)
        .replace(Regex("\\s+"), " ")
        .replace(Regex("[^\\p{L}\\p{N} ]"), "")
        .trim()

    companion object {
        /** Factory wired to the app's local Gujarati/Hindi/Latin screenshot OCR dispatcher. */
        fun forLanguage(context: Context, language: JarvisScreenOcr.Language): JarvisVideoFrameOcr =
            JarvisVideoFrameOcr(recognizeFrame = { bitmap -> JarvisScreenOcr.recognize(context, bitmap, language) })

        const val DEFAULT_MAX_FRAMES = 12
        const val DEFAULT_MAX_DURATION_MS = 10 * 60 * 1000L
        private const val SAMPLE_INTERVAL_MS = 5_000L
    }
}

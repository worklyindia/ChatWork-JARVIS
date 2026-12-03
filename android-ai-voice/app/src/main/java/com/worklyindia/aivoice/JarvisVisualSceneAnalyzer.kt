package com.worklyindia.aivoice

import android.graphics.Bitmap
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.objects.DetectedObject
import com.google.mlkit.vision.objects.ObjectDetection
import com.google.mlkit.vision.objects.defaults.ObjectDetectorOptions
import java.util.concurrent.TimeUnit

/**
 * Bounded, on-device visual cue extraction for foreground screenshots.
 * ML Kit returns coarse object categories and boxes, not full scene understanding.
 * Pixels remain in memory; only short category/region strings leave this class.
 */
internal object JarvisVisualSceneAnalyzer {
    fun describe(bitmap: Bitmap): String? {
        if (bitmap.isRecycled || bitmap.width <= 0 || bitmap.height <= 0) return null
        val detector = ObjectDetection.getClient(
            ObjectDetectorOptions.Builder()
                .setDetectorMode(ObjectDetectorOptions.SINGLE_IMAGE_MODE)
                .enableClassification()
                .enableMultipleObjects()
                .build()
        )
        return try {
            val objects = Tasks.await(
                detector.process(InputImage.fromBitmap(bitmap, 0)),
                5L,
                TimeUnit.SECONDS
            )
            summarize(objects, bitmap.width, bitmap.height)
        } catch (_: Exception) {
            null
        } finally {
            runCatching { detector.close() }
        }
    }

    internal fun summarize(objects: List<DetectedObject>, width: Int, height: Int): String? {
        if (width <= 0 || height <= 0) return null
        val cues = objects.take(12).mapNotNull { item ->
            val label = item.labels.maxByOrNull { it.confidence }
                ?.takeIf { it.confidence >= MIN_CONFIDENCE }
                ?.text ?: return@mapNotNull null
            val box = item.boundingBox
            val horizontal = region(box.centerX(), width, "left", "center", "right")
            val vertical = region(box.centerY(), height, "top", "middle", "bottom")
            "$label ($horizontal-$vertical)"
        }.distinct()
        return cues.takeIf { it.isNotEmpty() }?.joinToString(", ")
    }

    private fun region(value: Int, extent: Int, first: String, middle: String, last: String): String {
        val ratio = value.toFloat() / extent.toFloat()
        return when {
            ratio < 0.34f -> first
            ratio > 0.66f -> last
            else -> middle
        }
    }

    private const val MIN_CONFIDENCE = 0.55f
}

package com.worklyindia.aivoice

import android.content.Context
import android.graphics.Bitmap
import com.googlecode.tesseract.android.TessBaseAPI
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import javax.net.ssl.HttpsURLConnection

/** Chooses a local OCR backend by the configured speech/UI language. */
internal object JarvisOcrLanguagePolicy {
    enum class Engine { GUJARATI_TESSERACT, DEVANAGARI_MLKIT, LATIN_MLKIT }

    fun engineFor(language: String?): Engine {
        val normalized = language.orEmpty().trim().lowercase()
        return when {
            normalized == "gu" || normalized.startsWith("gu-") || normalized.startsWith("gu_") ->
                Engine.GUJARATI_TESSERACT
            normalized == "hi" || normalized.startsWith("hi-") || normalized.startsWith("hi_") ->
                Engine.DEVANAGARI_MLKIT
            else -> Engine.LATIN_MLKIT
        }
    }
}

/**
 * On-device Gujarati OCR using the official Tesseract tessdata_fast model.
 *
 * The model is downloaded only when Gujarati OCR is first requested, stored
 * privately, size-limited, and verified against its Git blob SHA-1 before use.
 * Screenshot pixels and OCR text are never uploaded by this class.
 */
internal object JarvisGujaratiOcr {
    private const val MODEL_URL =
        "https://raw.githubusercontent.com/tesseract-ocr/tessdata_fast/main/guj.traineddata"
    private const val MODEL_GIT_BLOB_SHA1 = "151b9aad2945e3103118e5d36eee288f631d985a"
    private const val MAX_MODEL_BYTES = 2_500_000L
    private val lock = Any()

    fun recognize(context: Context, bitmap: Bitmap): String? = synchronized(lock) {
        val model = ensureModel(context.applicationContext) ?: return@synchronized null
        val api = TessBaseAPI()
        try {
            if (!api.init(context.applicationContext.filesDir.absolutePath, "guj")) {
                return@synchronized null
            }
            api.setImage(bitmap)
            api.getUTF8Text()
                ?.replace(Regex("\\s+"), " ")
                ?.trim()
                ?.take(5_000)
                ?.takeIf { it.isNotBlank() }
        } catch (_: Exception) {
            null
        } finally {
            runCatching { api.recycle() }
        }
    }

    private fun ensureModel(context: Context): File? {
        val tessdata = File(context.filesDir, "tessdata")
        val target = File(tessdata, "guj.traineddata")
        if (isVerified(target)) return target
        if (!tessdata.exists() && !tessdata.mkdirs()) return null

        val temporary = File(tessdata, "guj.traineddata.part")
        temporary.delete()
        val connection = runCatching {
            (URL(MODEL_URL).openConnection() as HttpsURLConnection).apply {
                connectTimeout = 8_000
                readTimeout = 20_000
                instanceFollowRedirects = false
                requestMethod = "GET"
            }
        }.getOrNull() ?: return null

        try {
            if (connection.responseCode != HttpURLConnection.HTTP_OK) return null
            val declared = connection.contentLengthLong
            if (declared > MAX_MODEL_BYTES) return null
            connection.inputStream.buffered().use { input ->
                temporary.outputStream().buffered().use { output ->
                    val buffer = ByteArray(16 * 1024)
                    var total = 0L
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        total += count
                        if (total > MAX_MODEL_BYTES) return null
                        output.write(buffer, 0, count)
                    }
                }
            }
            if (!isVerified(temporary)) return null
            if (target.exists() && !target.delete()) return null
            if (!temporary.renameTo(target)) return null
            return target
        } catch (_: Exception) {
            return null
        } finally {
            connection.disconnect()
            if (temporary.exists()) temporary.delete()
        }
    }

    internal fun gitBlobSha1(content: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-1")
        digest.update("blob ${content.size}\u0000".toByteArray(Charsets.UTF_8))
        digest.update(content)
        return digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
    }

    private fun isVerified(file: File): Boolean {
        if (!file.isFile || file.length() !in 500_000L..MAX_MODEL_BYTES) return false
        return runCatching {
            val digest = MessageDigest.getInstance("SHA-1")
            digest.update("blob ${file.length()}\u0000".toByteArray(Charsets.UTF_8))
            file.inputStream().buffered(64 * 1024).use { input ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    digest.update(buffer, 0, count)
                }
            }
            digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) } ==
                MODEL_GIT_BLOB_SHA1
        }.getOrDefault(false)
    }
}

package com.worklyindia.aivoice

import android.content.Context
import android.os.Build
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * Sends one concise, redacted diagnostic per distinct error to Supabase.
 * Repeated occurrences update the same row's occurrence_count through the RPC.
 */
object JarvisErrorReporter {
    private const val PREFS = "jarvis_error_reporting"
    private const val ANNOUNCED_FINGERPRINTS = "announced_fingerprints"

    /** Returns true only the first time this exact error is seen on this installation. */
    fun report(context: Context, error: Throwable, module: String): Boolean {
        val safeMessage = redact(error.message ?: error.javaClass.simpleName).take(2000)
        val type = error.javaClass.simpleName.ifBlank { "UnknownError" }
        val fingerprint = sha256("$module|$type|$safeMessage")
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        // Track a bounded set, not only the immediately previous error. This prevents
        // A -> B -> A from speaking the same A error twice while allowing new errors.
        val seen = prefs.getStringSet(ANNOUNCED_FINGERPRINTS, emptySet()).orEmpty().toMutableSet()
        val announce = fingerprint !in seen
        if (announce) {
            seen.add(fingerprint)
            while (seen.size > 100) seen.remove(seen.first())
            prefs.edit().putStringSet(ANNOUNCED_FINGERPRINTS, seen).apply()
        }

        val stack = redact(error.stackTraceToString()).take(12000)
        Thread({
            runCatching { upload(context.applicationContext, fingerprint, type, safeMessage, module, stack) }
                .onFailure { android.util.Log.w("JarvisErrorReporter", "Could not upload diagnostic: ${it.javaClass.simpleName}") }
        }, "jarvis-error-upload").start()
        return announce
    }

    private fun upload(context: Context, fingerprint: String, type: String, message: String, module: String, stack: String) {
        val accessToken = SecureDeviceTokenStore.readAccessToken(context) ?: return
        val url = URL(BuildConfig.SUPABASE_URL.trimEnd('/') + "/rest/v1/rpc/jarvis_record_app_error")
        val connection = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 8000
            readTimeout = 12000
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("apikey", BuildConfig.SUPABASE_PUBLISHABLE_KEY)
            setRequestProperty("Authorization", "Bearer $accessToken")
        }
        try {
            val payload = JSONObject()
                .put("p_fingerprint", fingerprint)
                .put("p_error_type", type)
                .put("p_message", message)
                .put("p_module", module)
                .put("p_stack_trace", stack)
                .put("p_app_version", BuildConfig.VERSION_NAME)
                .put("p_app_version_code", BuildConfig.VERSION_CODE)
                .put("p_android_version", Build.VERSION.RELEASE)
                .put("p_device_model", Build.MODEL)
                .put("p_device_manufacturer", Build.MANUFACTURER)
            connection.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
            val code = connection.responseCode
            if (code !in 200..299) {
                val detail = connection.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty().take(500)
                android.util.Log.w("JarvisErrorReporter", "Supabase diagnostic upload failed: HTTP $code $detail")
            }
        } finally {
            connection.disconnect()
        }
    }

    private fun redact(value: String): String = value
        .replace(Regex("(?i)(Bearer\\s+)[A-Za-z0-9._~-]+"), "$1[REDACTED]")
        .replace(Regex("(?i)(api[_-]?key|access[_-]?token|refresh[_-]?token|password)(\\s*[:=]\\s*)[^\\s,;]+"), "$1$2[REDACTED]")
        .replace(Regex("AIza[0-9A-Za-z_-]{20,}"), "[REDACTED_KEY]")
        .replace(Regex("sk-[A-Za-z0-9_-]{16,}"), "[REDACTED_KEY]")

    private fun sha256(value: String): String =
        MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
}

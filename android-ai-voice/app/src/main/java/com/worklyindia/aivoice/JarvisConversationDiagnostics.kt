package com.worklyindia.aivoice

import android.content.Context
import android.os.Build
import android.util.Log
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID
import java.util.Locale
import java.util.Date
import java.util.TimeZone
import java.text.SimpleDateFormat
import java.util.concurrent.Executors

/**
 * Short-lived JARVIS conversation diagnostics. Events are uploaded asynchronously
 * with the signed-in user's Supabase session; the database enforces ownership and TTL.
 * Never send microphone audio, API keys, access tokens, or refresh tokens.
 */
object JarvisConversationDiagnostics {
    private val executor = Executors.newSingleThreadExecutor()
    private const val TAG = "JarvisDiagnostics"

    fun newSessionId(): String = UUID.randomUUID().toString()

    fun input(context: Context, sessionId: String, text: String, provider: String) =
        record(context, sessionId, "user_input", userText = text, provider = provider)

    fun reply(context: Context, sessionId: String, text: String, provider: String, model: String, durationMs: Long) =
        record(context, sessionId, "ai_reply", aiReply = text, provider = provider, model = model, durationMs = durationMs)

    fun action(context: Context, sessionId: String, command: String, result: String, provider: String, durationMs: Long, actionName: String = "mobile_action") =
        record(context, sessionId, "action", userText = command, aiReply = result, provider = provider,
            actionName = actionName, actionStatus = classifyActionResult(result), durationMs = durationMs)

    /** A returned string is not proof of execution; only explicit verifier-backed results count. */
    fun classifyActionResult(result: String): String {
        val value = result.lowercase(Locale.ROOT)
        return when {
            ("independently verified" in value && ("done:" in value || "opened and foreground" in value)) ->
                "verified_success"
            "paused" in value || "cancelled" in value || "canceled" in value -> "paused"
            "could not be independently verified" in value ||
                "couldn't be independently verified" in value ||
                "could not be verified" in value || "needs verification" in value -> "unverified"
            listOf("couldn't", "could not", "failed", "not connected", "android blocked", "unavailable").any { it in value } ->
                "failed"
            listOf("opening", "started", "search khol raha", "khol raha hoon").any { it in value } ->
                "started_unverified"
            else -> "result_returned"
        }
    }

    fun isVerifiedActionResult(result: String): Boolean =
        classifyActionResult(result) == "verified_success"

    fun stage(context: Context, sessionId: String, name: String, durationMs: Long? = null) =
        record(context, sessionId, "stage", stage = name, durationMs = durationMs)

    fun error(context: Context, sessionId: String, module: String, error: Throwable) =
        record(context, sessionId, "error", stage = module, errorType = error.javaClass.simpleName,
            errorMessage = error.message ?: error.javaClass.simpleName)

    private fun record(
        context: Context,
        sessionId: String,
        eventType: String,
        userText: String? = null,
        aiReply: String? = null,
        provider: String? = null,
        model: String? = null,
        actionName: String? = null,
        actionStatus: String? = null,
        errorType: String? = null,
        errorMessage: String? = null,
        stage: String? = null,
        durationMs: Long? = null
    ) {
        val app = context.applicationContext
        // Diagnostics are disabled by default and may only be uploaded after an
        // explicit user opt-in from the ChatWork privacy controls.
        if (!JarvisPrivacyControls.isDiagnosticsSharingEnabled(app)) return
        val body = JSONObject()
            .put("session_id", sessionId)
            .put("event_type", eventType)
            .put("metadata", JSONObject()
                .put("app_version", BuildConfig.VERSION_NAME)
                .put("android_version", Build.VERSION.RELEASE)
                .put("device_model", Build.MODEL.take(80))
                // Supabase timestamptz remains UTC; attach an explicit IST display time.
                .put("timezone", "Asia/Kolkata")
                .put("device_local_time_ist", SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSSXXX", Locale.US)
                    .apply { timeZone = TimeZone.getTimeZone("Asia/Kolkata") }
                    .format(Date())))
        fun put(name: String, value: String?) {
            if (!value.isNullOrBlank()) body.put(name, sanitize(value).take(8000))
        }
        put("provider", provider)
        put("model", model)
        put("action_name", actionName)
        put("action_status", actionStatus)
        put("error_type", errorType)
        put("stage", stage)
        if (durationMs != null) body.put("duration_ms", durationMs.coerceAtLeast(0))
        executor.execute {
            runCatching { upload(app, body, retry = true) }
                .onFailure { Log.w(TAG, "Diagnostic upload failed: ${it.javaClass.simpleName}") }
        }
    }

    private fun sanitize(raw: String): String {
        var value = raw
        value = value.replace(
            Regex("""(?i)\b(?:password|passcode|otp|one[- ]time code|api[_ -]?key|access token|refresh token|secret)\b.{0,100}"""),
            "[credential redacted]"
        )
        value = value.replace(Regex("""(?i)\bBearer\s+[A-Za-z0-9._~+/=-]+"""), "Bearer [redacted]")
        value = value.replace(Regex("""\b(?:sk-[A-Za-z0-9_-]{16,}|sb_secret_[A-Za-z0-9_-]{16,})\b"""), "[key redacted]")
        val messageCommand = Regex("""(?is)\b(?:send|bhej|bhejo|likh|forward)\b.{0,100}\b(?:message|msg|sms|whatsapp)\b|\b(?:message|msg|sms)\b.{0,100}\b(?:send|bhej|bhejo|forward)\b|\b(?:whatsapp|sms|telegram)\b.{0,120}\b(?:bhej|bhejo|send|likh)\b""")
        if (messageCommand.containsMatchIn(value)) value = "[message-related command redacted]"
        return value.take(8000)
    }

    private fun upload(context: Context, body: JSONObject, retry: Boolean) {
        val token = SecureDeviceTokenStore.readAccessToken(context) ?: return
        val connection = (URL(BuildConfig.SUPABASE_URL.trimEnd('/') +
            "/rest/v1/jarvis_conversation_diagnostics").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 5000
            readTimeout = 7000
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("apikey", BuildConfig.SUPABASE_PUBLISHABLE_KEY)
            setRequestProperty("Authorization", "Bearer $token")
            setRequestProperty("Prefer", "return=minimal")
        }
        try {
            connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val code = connection.responseCode
            if (code == 401 && retry) {
                val refresh = SecureDeviceTokenStore.readRefreshToken(context) ?: return
                val refreshed = refreshSession(context, refresh) ?: return
                SecureDeviceTokenStore.saveAuthSession(context, refreshed.first, refreshed.second)
                upload(context, body, retry = false)
                return
            }
            if (code !in 200..299) {
                Log.w(TAG, "Supabase returned HTTP $code for diagnostics")
            }
        } finally {
            connection.disconnect()
        }
    }

    private fun refreshSession(context: Context, refreshToken: String): Pair<String, String>? {
        val connection = (URL(BuildConfig.SUPABASE_URL.trimEnd('/') +
            "/auth/v1/token?grant_type=refresh_token").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 5000
            readTimeout = 7000
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("apikey", BuildConfig.SUPABASE_PUBLISHABLE_KEY)
        }
        return try {
            connection.outputStream.use {
                it.write(JSONObject().put("refresh_token", refreshToken).toString().toByteArray(Charsets.UTF_8))
            }
            if (connection.responseCode !in 200..299) return null
            val json = JSONObject(connection.inputStream.bufferedReader().use { it.readText() })
            val access = json.optString("access_token")
            val nextRefresh = json.optString("refresh_token")
            if (access.isBlank() || nextRefresh.isBlank()) null else access to nextRefresh
        } catch (error: Exception) {
            Log.w(TAG, "Session refresh for diagnostics failed: ${error.javaClass.simpleName}")
            null
        } finally {
            connection.disconnect()
        }
    }
}

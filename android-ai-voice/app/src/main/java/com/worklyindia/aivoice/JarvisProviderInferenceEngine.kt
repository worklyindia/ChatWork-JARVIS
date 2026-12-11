package com.worklyindia.aivoice

import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** One bounded inference request shared by every configured remote provider adapter. */
data class JarvisInferenceRequest(
    val prompt: String,
    val systemDirective: String,
    val temperature: Double,
    val maxOutputTokens: Int,
    val readTimeoutMs: Int
)

/** Wire format shared by the native provider adapters. */
internal enum class JarvisProviderProtocol { GEMINI, ANTHROPIC, OPENAI_COMPATIBLE }

internal fun resolveJarvisProviderProtocol(format: String): JarvisProviderProtocol =
    when (format.lowercase()) {
        "gemini" -> JarvisProviderProtocol.GEMINI
        "anthropic" -> JarvisProviderProtocol.ANTHROPIC
        else -> JarvisProviderProtocol.OPENAI_COMPATIBLE
    }

/** Visual/screen tasks must never cross the device boundary to a cloud provider. */
internal fun requiresLocalOnlyInference(
    taskClass: JarvisAdvancedCorePolicy.TaskClass,
    containsScreenEvidence: Boolean
): Boolean = containsScreenEvidence ||
    taskClass == JarvisAdvancedCorePolicy.TaskClass.VISUAL_ANALYSIS

/** Successful provider response. Credentials and request content are never included. */
data class JarvisInferenceResult(
    val text: String,
    val elapsedMs: Long
)

class JarvisProviderHttpException(
    val statusCode: Int,
    message: String,
    val retryAfterSeconds: Long? = null
) : IllegalStateException(message)

/** Executable inference contract; the default implementation speaks the configured provider wire protocol. */
interface JarvisInferenceEngine {
    fun generate(entry: JarvisApiStore.Entry, request: JarvisInferenceRequest): JarvisInferenceResult
}

/**
 * Native HTTPS adapter for Gemini, Anthropic and OpenAI-compatible endpoints
 * (including Groq and Cloudflare Workers AI). Redirects are disabled to avoid
 * forwarding API credentials to another host.
 */
object JarvisProviderInferenceEngine : JarvisInferenceEngine {
    private const val CONNECT_TIMEOUT_MS = 10_000
    private const val DEFAULT_READ_TIMEOUT_MS = 60_000
    private const val MAX_RESPONSE_BYTES = 1_048_576

    override fun generate(
        entry: JarvisApiStore.Entry,
        request: JarvisInferenceRequest
    ): JarvisInferenceResult {
        require(request.prompt.isNotBlank()) { "Enter a message first." }
        require(request.maxOutputTokens in 1..4096) { "Output token budget is invalid." }
        val protocol = resolveJarvisProviderProtocol(entry.provider.format)
        val endpoint = if (protocol == JarvisProviderProtocol.GEMINI) {
            entry.endpoint.trimEnd('/') + "/" + entry.model +
                ":generateContent?key=" + URLEncoder.encode(entry.apiKey, "UTF-8")
        } else entry.endpoint
        val url = URL(endpoint)
        require(url.protocol.equals("https", ignoreCase = true)) { "Provider endpoint must use HTTPS." }

        val connection = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = request.readTimeoutMs.coerceIn(5_000, 60_000).coerceAtMost(DEFAULT_READ_TIMEOUT_MS)
            doOutput = true
            useCaches = false
            instanceFollowRedirects = false
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("Accept", "application/json")
        }
        val startedAt = android.os.SystemClock.elapsedRealtime()
        try {
            val body = requestBody(entry, request, protocol)
            when (protocol) {
                JarvisProviderProtocol.ANTHROPIC -> {
                    connection.setRequestProperty("x-api-key", entry.apiKey)
                    connection.setRequestProperty("anthropic-version", "2023-06-01")
                }
                JarvisProviderProtocol.GEMINI -> Unit
                JarvisProviderProtocol.OPENAI_COMPATIBLE ->
                    connection.setRequestProperty("Authorization", "Bearer " + entry.apiKey)
            }
            connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val raw = stream?.use(::readBoundedUtf8).orEmpty()
            val json = runCatching { JSONObject(raw) }.getOrElse { JSONObject() }
            if (status !in 200..299) {
                val cloudflareMessage = json.optJSONArray("errors")
                    ?.optJSONObject(0)?.optString("message").orEmpty()
                val providerMessage = json.optJSONObject("error")?.optString("message")
                    ?.ifBlank { json.optString("message") }.orEmpty()
                val message = cloudflareMessage.ifBlank { providerMessage }
                    .ifBlank { "Provider request failed." }
                val retryAfter = connection.getHeaderField("Retry-After")
                    ?.trim()?.toLongOrNull()?.coerceIn(1L, 3600L)
                throw JarvisProviderHttpException(status, "HTTP $status: " + message.take(300), retryAfter)
            }
            val answer = extractText(protocol, json).trim()
            check(answer.isNotBlank()) { "Provider returned an empty response." }
            return JarvisInferenceResult(
                answer,
                (android.os.SystemClock.elapsedRealtime() - startedAt).coerceAtLeast(0L)
            )
        } finally {
            connection.disconnect()
        }
    }

    private fun requestBody(
        entry: JarvisApiStore.Entry,
        request: JarvisInferenceRequest,
        protocol: JarvisProviderProtocol
    ): JSONObject {
        val prompt = request.prompt.take(12_000)
        return when (protocol) {
            JarvisProviderProtocol.GEMINI -> JSONObject()
                .put("contents", JSONArray().put(JSONObject()
                    .put("role", "user")
                    .put("parts", JSONArray().put(JSONObject().put("text", prompt)))))
                .put("systemInstruction", JSONObject()
                    .put("parts", JSONArray().put(JSONObject().put("text", request.systemDirective))))
                .put("generationConfig", JSONObject()
                    .put("temperature", request.temperature)
                    .put("maxOutputTokens", request.maxOutputTokens))
            JarvisProviderProtocol.ANTHROPIC -> JSONObject()
                .put("model", entry.model)
                .put("max_tokens", request.maxOutputTokens)
                .put("system", request.systemDirective)
                .put("messages", JSONArray().put(JSONObject()
                    .put("role", "user").put("content", prompt)))
            JarvisProviderProtocol.OPENAI_COMPATIBLE -> JSONObject()
                .put("model", entry.model)
                .put("messages", JSONArray()
                    .put(JSONObject().put("role", "system").put("content", request.systemDirective))
                    .put(JSONObject().put("role", "user").put("content", prompt)))
                .put("temperature", request.temperature)
                .put("max_tokens", request.maxOutputTokens)
        }
    }

    private fun extractText(protocol: JarvisProviderProtocol, json: JSONObject): String = when (protocol) {
        JarvisProviderProtocol.GEMINI -> {
            val parts = json.optJSONArray("candidates")?.optJSONObject(0)
                ?.optJSONObject("content")?.optJSONArray("parts") ?: JSONArray()
            (0 until parts.length()).mapNotNull { index ->
                parts.optJSONObject(index)?.optString("text")?.takeIf { it.isNotBlank() }
            }.joinToString("\\n")
        }
        JarvisProviderProtocol.ANTHROPIC -> {
            val blocks = json.optJSONArray("content") ?: JSONArray()
            (0 until blocks.length()).mapNotNull { index ->
                blocks.optJSONObject(index)?.takeIf { it.optString("type") == "text" }
                    ?.optString("text")?.takeIf { it.isNotBlank() }
            }.joinToString("\\n")
        }
        JarvisProviderProtocol.OPENAI_COMPATIBLE -> {
            val content = json.optJSONArray("choices")?.optJSONObject(0)
                ?.optJSONObject("message")?.opt("content")
            when (content) {
                is String -> content
                is JSONArray -> (0 until content.length()).mapNotNull { index ->
                    content.optJSONObject(index)?.optString("text")?.takeIf { it.isNotBlank() }
                }.joinToString("\\n")
                else -> ""
            }
        }
    }

    private fun readBoundedUtf8(input: InputStream): String {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(8_192)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            if (output.size() + count > MAX_RESPONSE_BYTES) {
                throw IllegalStateException("Provider response exceeded the 1 MB safety limit.")
            }
            output.write(buffer, 0, count)
        }
        return output.toString(Charsets.UTF_8.name())
    }
}

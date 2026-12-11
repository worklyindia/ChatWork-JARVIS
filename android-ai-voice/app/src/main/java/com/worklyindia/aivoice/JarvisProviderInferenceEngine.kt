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

/** Providers/models whose current chat APIs use the modern completion-token field. */
internal fun usesMaxCompletionTokens(providerId: String): Boolean =
    providerId in setOf("openai", "groq", "cloudflare")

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
 * Extracts user-facing text from supported provider response shapes. Does not expose
 * hidden reasoning; tool-call-only responses are reported as unsupported rather than
 * being mislabeled as an invalid API key.
 */
internal fun extractJarvisProviderText(protocol: JarvisProviderProtocol, json: JSONObject): String {
    return when (protocol) {
    JarvisProviderProtocol.GEMINI -> {
        val parts = json.optJSONArray("candidates")?.optJSONObject(0)
            ?.optJSONObject("content")?.optJSONArray("parts") ?: JSONArray()
        (0 until parts.length()).mapNotNull { index ->
            val part = parts.optJSONObject(index) ?: return@mapNotNull null
            part.optString("text").takeIf { it.isNotBlank() }
        }.joinToString("\n")
    }
    JarvisProviderProtocol.ANTHROPIC -> {
        val blocks = json.optJSONArray("content") ?: JSONArray()
        (0 until blocks.length()).mapNotNull { index ->
            val block = blocks.optJSONObject(index) ?: return@mapNotNull null
            if (block.optString("type") != "text") null
            else block.optString("text").takeIf { it.isNotBlank() }
        }.joinToString("\n")
    }
    JarvisProviderProtocol.OPENAI_COMPATIBLE -> {
        val choice = json.optJSONArray("choices")?.optJSONObject(0) ?: return ""
        val message = choice.optJSONObject("message") ?: return ""
        when (val content = message.opt("content")) {
            is String -> content
            is JSONArray -> (0 until content.length()).mapNotNull { index ->
                when (val part = content.opt(index)) {
                    is JSONObject -> part.optString("text").takeIf { it.isNotBlank() }
                    is String -> part.takeIf { it.isNotBlank() }
                    else -> null
                }
            }.joinToString("\n")
            else -> ""
        }
    }
    }
}

/** Actionable, bounded diagnostics without echoing prompts, response bodies or credentials. */
/** JSONObject.optString() turns JSONObject.NULL into the literal string "null"; reject non-string/null values. */
private fun nonNullJsonText(value: Any?): String = (value as? String).orEmpty().trim()

internal fun describeEmptyProviderResponse(protocol: JarvisProviderProtocol, json: JSONObject): String = when (protocol) {
    JarvisProviderProtocol.GEMINI -> {
        val candidate = json.optJSONArray("candidates")?.optJSONObject(0)
        val finish = candidate?.optString("finishReason").orEmpty()
        val block = json.optJSONObject("promptFeedback")?.optString("blockReason").orEmpty()
        when {
            block.isNotBlank() -> "Gemini returned no text: prompt blocked ($block). Review the request and safety settings."
            finish.isNotBlank() -> "Gemini returned no text (finishReason=$finish). Check model output limits or content filtering."
            else -> "Gemini returned HTTP success but no candidate text. Check the selected model and response payload format."
        }
    }
    JarvisProviderProtocol.ANTHROPIC -> {
        val stop = json.optString("stop_reason").orEmpty()
        if (stop.isNotBlank()) "Anthropic returned no text (stop_reason=$stop). The response may contain non-text blocks."
        else "Anthropic returned HTTP success but no text content blocks."
    }
    JarvisProviderProtocol.OPENAI_COMPATIBLE -> {
        val choice = json.optJSONArray("choices")?.optJSONObject(0)
        val message = choice?.optJSONObject("message")
        val finish = choice?.optString("finish_reason").orEmpty()
        when {
            choice == null -> "Provider returned HTTP success but no choices. Check the endpoint and model response format."
            message?.optJSONArray("tool_calls")?.length()?.let { it > 0 } == true ->
                "Provider returned tool calls without text. This JARVIS request expects a text/JSON reply; disable tool-only output or use a compatible model."
            nonNullJsonText(message?.opt("refusal")).isNotBlank() ->
                "Provider refused the request: " + nonNullJsonText(message?.opt("refusal")).take(180)
            nonNullJsonText(message?.opt("reasoning")).isNotBlank() ||
                nonNullJsonText(message?.opt("reasoning_content")).isNotBlank() ->
                "Provider returned reasoning but no final text. Check the model's reasoning/output configuration."
            finish.isNotBlank() -> "Provider returned no message text (finish_reason=$finish). Check model compatibility and output-token limits."
            else -> "Provider returned HTTP success but no usable message.content. Check the selected model and OpenAI-compatible endpoint."
        }
    }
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
                    ?.optJSONObject(0)?.let { jsonScalarString(it, "message") }.orEmpty()
                val providerMessage = jsonScalarString(json.optJSONObject("error"), "message")
                    .ifBlank { jsonScalarString(json, "message") }
                val message = cloudflareMessage.ifBlank { providerMessage }
                    .ifBlank { "Provider request failed." }
                val retryAfter = connection.getHeaderField("Retry-After")
                    ?.trim()?.toLongOrNull()?.coerceIn(1L, 3600L)
                throw JarvisProviderHttpException(status, "HTTP $status: " + message.take(300), retryAfter)
            }
            val answer = extractText(protocol, json).trim()
            check(answer.isNotBlank()) { describeEmptyProviderResponse(protocol, json) }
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
            JarvisProviderProtocol.OPENAI_COMPATIBLE -> {
                val isGroq = entry.provider.id == "groq"
                val isGroqGptOss = isGroq && entry.model.startsWith("openai/gpt-oss-", ignoreCase = true)
                val messages = if (isGroq) {
                    // Groq's reasoning-model guidance recommends putting instructions
                    // in the user message rather than sending a system role. GPT-OSS
                    // must return ordinary assistant text; JARVIS has no tool schema here.
                    val groqInstructions = request.systemDirective + if (isGroqGptOss) {
                        "\n\nReturn a normal user-facing answer in assistant content only. Do not call, invent, simulate or emit any tool/function call."
                    } else ""
                    JSONArray().put(
                        JSONObject()
                            .put("role", "user")
                            .put("content", "Instructions:\n" + groqInstructions +
                                "\n\nTask:\n" + prompt)
                    )
                } else {
                    JSONArray()
                        .put(JSONObject().put("role", "system").put("content", request.systemDirective))
                        .put(JSONObject().put("role", "user").put("content", prompt))
                }
                JSONObject()
                    .put("model", entry.model)
                    .put("messages", messages)
                    .put("temperature", request.temperature)
                    .put(
                        if (usesMaxCompletionTokens(entry.provider.id)) "max_completion_tokens" else "max_tokens",
                        when {
                            isGroqGptOss -> 4096
                            isGroq -> maxOf(request.maxOutputTokens, 1024)
                            entry.provider.id == "cloudflare" && entry.model.contains("glm-4.7-flash", ignoreCase = true) -> 4096
                            else -> request.maxOutputTokens
                        }
                    )
                    .apply {
                        // Groq GPT-OSS can attempt unsupported tool calls despite an
                        // ordinary chat request. Explicitly disallow tools and reduce
                        // sampling variance so it returns final assistant text.
                        if (isGroq) put("include_reasoning", false)
                        if (isGroqGptOss) {
                            put("reasoning_effort", "low")
                            put("tool_choice", "none")
                            put("temperature", 0.0)
                        }
                    }
            }
        }
    }

    private fun extractText(protocol: JarvisProviderProtocol, json: JSONObject): String =
        extractJarvisProviderText(protocol, json)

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

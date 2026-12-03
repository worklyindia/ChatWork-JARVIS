package com.worklyindia.aivoice

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URI
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.ConcurrentHashMap

/**
 * Restricted MCP Streamable HTTP client.
 *
 * Only HTTPS servers explicitly supplied in trustedServers are callable.
 * It implements initialize, tools/list and tools/call JSON-RPC requests.
 * Tool outputs are untrusted data; callers must validate them before use.
 */
class JarvisMcpClient(
    trustedServers: Set<String>,
    private val connectTimeoutMs: Int = 8_000,
    private val readTimeoutMs: Int = 15_000,
    private val maxResponseBytes: Int = 1_000_000,
    private val authorizationHeader: ((String) -> String?)? = null,
    private val connectionFactory: (URL) -> HttpURLConnection = { it.openConnection() as HttpURLConnection }
) {
    data class Server(val endpoint: String, val allowedTools: Set<String>)
    data class Tool(val name: String, val description: String, val inputSchema: JSONObject, val readOnlyHint: Boolean = false, val destructiveHint: Boolean = false, val idempotentHint: Boolean = false)
    data class CallResult(val text: List<String>, val isError: Boolean)

    private val trustedEndpoints = trustedServers.map { canonicalEndpoint(it) }.toSet()
    private val ids = AtomicInteger(1)
    private val sessions = ConcurrentHashMap<String, String>()
    private val activeRequests = ConcurrentHashMap<String, HttpURLConnection>()

    init {
        require(connectTimeoutMs in 1_000..30_000)
        require(readTimeoutMs in 1_000..60_000)
        require(maxResponseBytes in 1_024..2_000_000)
    }

    fun initialize(server: Server): JSONObject {
        validate(server)
        val response = request(server, "initialize", JSONObject()
            .put("protocolVersion", "2025-03-26")
            .put("capabilities", JSONObject())
            .put("clientInfo", JSONObject().put("name", "ChatWork-JARVIS").put("version", "1.0")))
        val result = response.optJSONObject("result") ?: error("MCP initialize response has no result.")
        val version = result.optString("protocolVersion")
        require(version.isNotBlank()) { "MCP server did not negotiate a protocol version." }
        requestNotification(server, "notifications/initialized", JSONObject())
        return result
    }

    fun listTools(server: Server, cancellationId: String = UUID.randomUUID().toString()): List<Tool> {
        validate(server)
        val response = request(server, "tools/list", JSONObject(), cancellationId)
        val items = response.optJSONObject("result")?.optJSONArray("tools")
            ?: error("MCP tools/list response is malformed.")
        return (0 until items.length()).map { index ->
            val item = items.getJSONObject(index)
            val name = item.optString("name")
            require(name.matches(Regex("[A-Za-z0-9_.-]{1,128}"))) { "Invalid MCP tool name." }
            val annotations = item.optJSONObject("annotations") ?: JSONObject()
            val schema = item.optJSONObject("inputSchema")
                ?: error("MCP tool '$name' has no valid inputSchema.")
            require(schema.optString("type") == "object" && schema.toString().length <= 64_000) {
                "MCP tool '$name' has an unsupported or oversized input schema."
            }
            Tool(
                name,
                item.optString("description").take(500),
                schema,
                readOnlyHint = annotations.optBoolean("readOnlyHint", false),
                destructiveHint = annotations.optBoolean("destructiveHint", false),
                idempotentHint = annotations.optBoolean("idempotentHint", false)
            )
        }
    }

    fun callTool(server: Server, toolName: String, arguments: JSONObject, cancellationId: String = UUID.randomUUID().toString()): CallResult {
        validate(server)
        require(toolName in server.allowedTools) { "MCP tool is not allow-listed: $toolName" }
        require(arguments.toString().length <= 32_000) { "MCP tool arguments are too large." }
        val descriptor = listTools(server, cancellationId).firstOrNull { it.name == toolName }
            ?: error("MCP server did not advertise the allow-listed tool.")
        validateArguments(descriptor.inputSchema, arguments)
        val response = request(server, "tools/call", JSONObject()
            .put("name", toolName)
            .put("arguments", arguments), cancellationId)
        val result = response.optJSONObject("result") ?: error("MCP tools/call response is malformed.")
        val content = result.optJSONArray("content") ?: JSONArray()
        val text = (0 until content.length()).mapNotNull { i ->
            content.optJSONObject(i)?.takeIf { it.optString("type") == "text" }
                ?.optString("text")?.take(8_000)
        }.take(32).toMutableList()
        result.optJSONObject("structuredContent")?.let { text.add("Structured result: " + it.toString().take(8_000)) }
        return CallResult(text, result.optBoolean("isError", false))
    }


    private fun validateArguments(schema: JSONObject, arguments: JSONObject) {
        require(schema.toString().length <= 64_000) { "MCP input schema is too large." }
        validateSchemaValue(schema, arguments, "arguments", 0)
    }

    private fun validateSchemaValue(schema: JSONObject, value: Any?, path: String, depth: Int) {
        require(depth <= 8) { "MCP schema nesting is too deep at $path." }
        val supportedKeys = setOf(
            "type", "required", "additionalProperties", "enum", "minimum", "maximum",
            "minLength", "maxLength", "minItems", "maxItems", "properties", "items"
        )
        val schemaKeys = schema.keys()
        while (schemaKeys.hasNext()) {
            val key = schemaKeys.next()
            require(key in supportedKeys) { "Unsupported MCP schema keyword '$key' at $path." }
        }
        if (schema.has("additionalProperties")) {
            require(schema.opt("additionalProperties") is Boolean) { "MCP additionalProperties must be boolean at $path." }
        }
        if (schema.has("required")) require(schema.optJSONArray("required") != null) {
            "MCP required must be an array at $path."
        }
        if (schema.has("properties")) require(schema.optJSONObject("properties") != null) {
            "MCP properties must be an object at $path."
        }
        if (schema.has("items")) require(schema.optJSONObject("items") != null) {
            "MCP items must be an object at $path."
        }
        if (schema.has("enum")) require(schema.optJSONArray("enum") != null) {
            "MCP enum must be an array at $path."
        }
        val type = schema.opt("type")
        val valid = when (type) {
            null -> true
            "object" -> value is JSONObject
            "array" -> value is JSONArray
            "string" -> value is String
            "boolean" -> value is Boolean
            "integer" -> value is Number && value.toDouble().isFinite() && value.toDouble() % 1.0 == 0.0
            "number" -> value is Number && value.toDouble().isFinite()
            "null" -> value == null || value === JSONObject.NULL
            else -> false
        }
        require(valid) { "MCP value at $path does not match schema type '$type'." }
        val enumValues = schema.optJSONArray("enum")
        if (enumValues != null) {
            require((0 until enumValues.length()).any { enumValues.opt(it).toString() == value.toString() }) {
                "MCP value at $path is not in its allowed enum."
            }
        }
        when (value) {
            is JSONObject -> {
                require(value.length() <= 100) { "Too many MCP object properties at $path." }
                val required = schema.optJSONArray("required") ?: JSONArray()
                for (i in 0 until required.length()) {
                    val rawKey = required.opt(i)
                    require(rawKey is String && rawKey.isNotBlank()) { "Invalid required MCP property at $path." }
                    require(value.has(rawKey) && !value.isNull(rawKey)) { "Missing required MCP argument: $path.$rawKey" }
                }
                val properties = schema.optJSONObject("properties") ?: JSONObject()
                val keys = value.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    val childSchema = properties.optJSONObject(key)
                    if (childSchema == null) {
                        require(schema.optBoolean("additionalProperties", true)) {
                            "Unexpected MCP argument: $path.$key"
                        }
                    } else {
                        validateSchemaValue(childSchema, value.opt(key), "$path.$key", depth + 1)
                    }
                }
            }
            is JSONArray -> {
                require(value.length() <= schema.optInt("maxItems", 1_000)) { "Too many array items at $path." }
                require(value.length() >= schema.optInt("minItems", 0)) { "Too few array items at $path." }
                val itemSchema = schema.optJSONObject("items")
                if (itemSchema != null) for (i in 0 until value.length()) {
                    validateSchemaValue(itemSchema, value.opt(i), "$path[$i]", depth + 1)
                }
            }
            is String -> {
                require(value.length <= schema.optInt("maxLength", 32_000)) { "String is too long at $path." }
                require(value.length >= schema.optInt("minLength", 0)) { "String is too short at $path." }
            }
            is Number -> {
                val number = value.toDouble()
                if (schema.has("minimum")) require(number >= schema.optDouble("minimum")) { "Number is below minimum at $path." }
                if (schema.has("maximum")) require(number <= schema.optDouble("maximum")) { "Number is above maximum at $path." }
            }
        }
    }

    private fun canonicalEndpoint(value: String): String {
        val uri = URI(value).normalize()
        require(uri.scheme.equals("https", true) && !uri.host.isNullOrBlank())
        require(uri.userInfo == null && uri.query == null && uri.fragment == null)
        val host = uri.host.lowercase()
        val port = if (uri.port == 443) -1 else uri.port
        val path = uri.path.orEmpty().trimEnd('/')
        return URI("https", null, host, port, path.ifBlank { "/" }, null, null).toASCIIString().trimEnd('/')
    }

    private fun validate(server: Server) {
        val uri = URI(server.endpoint)
        require(uri.scheme.equals("https", true) && !uri.host.isNullOrBlank()) { "MCP requires an HTTPS hostname." }
        require(uri.userInfo == null && uri.query == null && uri.fragment == null) { "MCP endpoint must not contain credentials, query or fragment." }
        require(canonicalEndpoint(server.endpoint) in trustedEndpoints) { "MCP endpoint is not explicitly trusted." }
        require(server.allowedTools.size <= 100) { "Too many allow-listed MCP tools." }
    }

    fun cancelRequest(cancellationId: String): Boolean = activeRequests.remove(cancellationId)?.let { connection ->
        runCatching { connection.disconnect() }
        true
    } ?: false

    fun cancelAllRequests() {
        activeRequests.keys.toList().forEach(::cancelRequest)
    }

    private fun request(server: Server, method: String, params: JSONObject, cancellationId: String = UUID.randomUUID().toString()): JSONObject {
        val id = ids.getAndIncrement()
        val body = JSONObject()
            .put("jsonrpc", "2.0")
            .put("id", id)
            .put("method", method)
            .put("params", params)
        val response = post(server, body, cancellationId = cancellationId)
        val error = response.optJSONObject("error")
        if (error != null) error("MCP $method failed: ${error.optString("message").take(300)}")
        require(response.optInt("id", -1) == id) { "MCP response ID mismatch." }
        require(response.optString("jsonrpc") == "2.0") { "Invalid MCP JSON-RPC response." }
        return response
    }

    private fun requestNotification(server: Server, method: String, params: JSONObject) {
        post(server, JSONObject().put("jsonrpc", "2.0").put("method", method).put("params", params), expectResponse = false)
    }

    private fun post(server: Server, payload: JSONObject, expectResponse: Boolean = true, cancellationId: String? = null): JSONObject {
        val connection = connectionFactory(URL(server.endpoint)).apply {
            requestMethod = "POST"
            instanceFollowRedirects = false
            connectTimeout = connectTimeoutMs
            readTimeout = readTimeoutMs
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("Accept", "application/json, text/event-stream")
            sessions[server.endpoint]?.let { setRequestProperty("Mcp-Session-Id", it) }
            authorizationHeader?.invoke(server.endpoint)?.takeIf { it.startsWith("Bearer ") && it.length <= 8_192 }
                ?.let { setRequestProperty("Authorization", it) }
        }
        cancellationId?.let { activeRequests[it] = connection }
        try {
            connection.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
            val status = connection.responseCode
            val session = connection.getHeaderField("Mcp-Session-Id")
            if (!session.isNullOrBlank()) synchronized(sessions) { sessions[server.endpoint] = session }
            require(status in 200..299) { "MCP HTTP $status" }
            if (!expectResponse && (status == 202 || status == 204 || connection.contentLengthLong == 0L)) return JSONObject()
            val stream = connection.inputStream
            val bytes = stream.use { input ->
                val output = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(8_192)
                var total = 0
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    total += count
                    require(total <= maxResponseBytes) { "MCP response exceeded size limit." }
                    output.write(buffer, 0, count)
                }
                output.toByteArray()
            }
            val raw = String(bytes, Charsets.UTF_8).replace("\r\n", "\n").trim()
            if (!expectResponse && raw.isBlank()) return JSONObject()
            val jsonText = if (connection.contentType.orEmpty().contains("text/event-stream", true) || raw.contains("data:")) {
                raw.split("\n\n").asReversed().firstNotNullOfOrNull { block ->
                    val data = block.lineSequence().filter { it.startsWith("data:") }
                        .joinToString("\n") { it.removePrefix("data:").trim() }
                    data.takeIf { it.isNotBlank() && it != "[DONE]" }
                } ?: error("MCP event stream did not contain a JSON-RPC message.")
            } else raw
            return JSONObject(jsonText)
        } finally {
            cancellationId?.let { activeRequests.remove(it, connection) }
            connection.disconnect()
        }
    }
}

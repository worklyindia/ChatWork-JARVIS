package com.worklyindia.aivoice

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.net.URLEncoder

/**
 * Narrow Home Assistant REST adapter for explicitly paired instances.
 * No discovery, arbitrary-URL, or credential-storage behavior is provided.
 * The caller supplies a token and explicit service allow-list.
 */
class JarvisHomeAssistantClient(
    baseEndpoint: String,
    private val accessToken: () -> String?,
    private val allowedServices: Set<String>,
    private val confirmSensitiveWrite: (domain: String, service: String, payload: JSONObject) -> Boolean,
    private val connectionFactory: (URL) -> HttpURLConnection = { it.openConnection() as HttpURLConnection },
    private val connectTimeoutMs: Int = 5_000,
    private val readTimeoutMs: Int = 8_000,
    private val maxResponseBytes: Int = 256 * 1024
) {
    private val base: URI = validateBaseEndpoint(baseEndpoint)
    private val services = allowedServices.toSet()

    data class Result(val statusCode: Int, val body: String)

    init {
        require(connectTimeoutMs in 1_000..15_000)
        require(readTimeoutMs in 1_000..20_000)
        require(maxResponseBytes in 1_024..1_000_000)
        require(services.size <= 100 && services.all { it.matches(SERVICE_ID) }) {
            "Home Assistant services must be explicitly allow-listed."
        }
    }

    /** Read the entity catalogue for explicit, unique friendly-name resolution. */
    fun listStates(): Result = request("GET", "/api/states", null)

    /** Read Home Assistant's installed domain/service catalogue. */
    fun listServices(): Result = request("GET", "/api/services", null)

    fun getState(entityId: String): Result {
        require(entityId.matches(ENTITY_ID)) { "Invalid Home Assistant entity id." }
        return request("GET", "/api/states/" + pathSegment(entityId), null)
    }

    fun callService(domain: String, service: String, payload: JSONObject): Result {
        require(domain.matches(ID)) { "Invalid Home Assistant domain." }
        require(service.matches(ID)) { "Invalid Home Assistant service." }
        require("$domain.$service" in services) { "Home Assistant service is not allow-listed." }
        require(payload.toString().length <= 16_000) { "Home Assistant service payload is too large." }
        if (domain in SENSITIVE_DOMAINS) {
            require(confirmSensitiveWrite(domain, service, JSONObject(payload.toString()))) {
                "User confirmation is required for this Home Assistant action."
            }
        }
        return request("POST", "/api/services/$domain/$service", JSONObject(payload.toString()))
    }

    private fun request(method: String, path: String, payload: JSONObject?): Result {
        val token = accessToken()?.trim().orEmpty()
        require(token.isNotBlank() && token.length <= 8_192 && token.none { it.isISOControl() }) {
            "Home Assistant access token is unavailable or invalid."
        }
        val basePath = base.path.orEmpty().trimEnd('/') + "/"
        val baseDirectory = URI(base.scheme, null, base.host, base.port, basePath, null, null)
        val uri = baseDirectory.resolve(path.removePrefix("/"))
        val connection = connectionFactory(URL(uri.toASCIIString()))
        try {
            connection.connectTimeout = connectTimeoutMs
            connection.readTimeout = readTimeoutMs
            connection.instanceFollowRedirects = false
            connection.requestMethod = method
            connection.setRequestProperty("Authorization", "Bearer $token")
            connection.setRequestProperty("Accept", "application/json")
            if (payload != null) {
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                connection.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
            }
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val body = stream?.use { input ->
                val output = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(8 * 1024)
                var total = 0
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    total += count
                    require(total <= maxResponseBytes) { "Home Assistant response exceeded the size limit." }
                    output.write(buffer, 0, count)
                }
                String(output.toByteArray(), Charsets.UTF_8)
            }.orEmpty()
            require(status in 200..299) { "Home Assistant returned HTTP $status: ${body.take(300)}" }
            return Result(status, body)
        } finally {
            connection.disconnect()
        }
    }

    companion object {
        private val ID = Regex("[a-z][a-z0-9_]{0,63}")
        private val SERVICE_ID = Regex("[a-z][a-z0-9_]{0,63}\\.[a-z][a-z0-9_]{0,63}")
        private val ENTITY_ID = Regex("[a-z][a-z0-9_]{0,63}\\.[a-z0-9_]{1,128}")
        private val SENSITIVE_DOMAINS = setOf("lock", "alarm_control_panel", "cover", "garage_door", "valve", "lawn_mower", "water_heater", "remote", "automation", "script", "button")

        internal fun validateBaseEndpoint(value: String): URI {
            require(value.length <= 2_048) { "Home Assistant endpoint is too long." }
            val uri = URI(value.trim()).normalize()
            val scheme = uri.scheme?.lowercase()
            val host = uri.host?.lowercase()
            require(scheme == "https") { "Home Assistant endpoint must use HTTPS." }
            require(!host.isNullOrBlank() && uri.userInfo == null && uri.query == null && uri.fragment == null) {
                "Home Assistant endpoint must be a clean origin or base path."
            }
            require(uri.port == -1 || uri.port in 1..65_535) { "Invalid Home Assistant endpoint port." }
            val path = uri.path.orEmpty().trimEnd('/')
            require(!path.split('/').any { it == ".." }) { "Home Assistant endpoint path is invalid." }
            return URI(scheme, null, host, uri.port, path, null, null)
        }

        private fun pathSegment(value: String): String =
            URLEncoder.encode(value, Charsets.UTF_8.name()).replace("+", "%20")
    }
}

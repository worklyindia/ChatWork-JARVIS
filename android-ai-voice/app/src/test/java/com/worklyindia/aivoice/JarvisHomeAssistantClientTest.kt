package com.worklyindia.aivoice

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class JarvisHomeAssistantClientTest {
    @Test
    fun requiresHttpsForEveryHomeAssistantEndpoint() {
        assertEquals("https", JarvisHomeAssistantClient.validateBaseEndpoint("https://ha.example.com").scheme)
        assertThrows(IllegalArgumentException::class.java) {
            JarvisHomeAssistantClient.validateBaseEndpoint("http://192.168.1.20:8123")
        }
        assertThrows(IllegalArgumentException::class.java) {
            JarvisHomeAssistantClient.validateBaseEndpoint("http://homeassistant.local:8123")
        }
    }

    @Test
    fun rejectsPublicPlainHttpAndCredentialBearingEndpoint() {
        assertThrows(IllegalArgumentException::class.java) {
            JarvisHomeAssistantClient.validateBaseEndpoint("http://ha.example.com")
        }
        assertThrows(IllegalArgumentException::class.java) {
            JarvisHomeAssistantClient.validateBaseEndpoint("https://user:pass@ha.example.com")
        }
    }

    @Test
    fun rejectsServiceOutsideExplicitAllowListBeforeNetworkAccess() {
        var networkOpened = false
        val client = JarvisHomeAssistantClient(
            baseEndpoint = "https://ha.example.com",
            accessToken = { "test-token" },
            allowedServices = setOf("light.turn_on"),
            confirmSensitiveWrite = { _, _, _ -> true },
            connectionFactory = {
                networkOpened = true
                throw AssertionError("Network must not be opened for a disallowed service.")
            }
        )
        assertThrows(IllegalArgumentException::class.java) {
            client.callService("switch", "turn_on", JSONObject().put("entity_id", "switch.test"))
        }
        assertFalse(networkOpened)
    }

    @Test
    fun sensitiveWriteRequiresConfirmation() {
        var networkOpened = false
        val client = JarvisHomeAssistantClient(
            baseEndpoint = "https://ha.example.com",
            accessToken = { "test-token" },
            allowedServices = setOf("lock.unlock"),
            confirmSensitiveWrite = { _, _, _ -> false },
            connectionFactory = {
                networkOpened = true
                throw AssertionError("Network must not be opened before confirmation.")
            }
        )
        assertThrows(IllegalArgumentException::class.java) {
            client.callService("lock", "unlock", JSONObject().put("entity_id", "lock.front_door"))
        }
        assertFalse(networkOpened)
    }

    @Test
    fun sensitiveWriteConfirmationIsRequiredOnlyForSensitiveDomains() {
        var asked = false
        val client = JarvisHomeAssistantClient(
            baseEndpoint = "https://ha.example.com",
            accessToken = { null },
            allowedServices = setOf("light.turn_on"),
            confirmSensitiveWrite = { _, _, _ -> asked = true; true },
            connectionFactory = { throw AssertionError("Missing token must stop before network.") }
        )
        assertThrows(IllegalArgumentException::class.java) {
            client.callService("light", "turn_on", JSONObject().put("entity_id", "light.office"))
        }
        assertFalse(asked)
    }

    @Test
    fun sendsAllowListedServiceWithBearerTokenAndJsonBody() {
        lateinit var connection: RecordingConnection
        val client = JarvisHomeAssistantClient(
            baseEndpoint = "https://ha.example.com",
            accessToken = { "secret-test-token" },
            allowedServices = setOf("light.turn_on"),
            confirmSensitiveWrite = { _, _, _ -> true },
            connectionFactory = { url -> RecordingConnection(url).also { connection = it } }
        )
        val result = client.callService(
            "light",
            "turn_on",
            JSONObject().put("entity_id", "light.office")
        )
        assertEquals(200, result.statusCode)
        assertEquals("Bearer secret-test-token", connection.getRequestProperty("Authorization"))
        assertEquals("POST", connection.requestMethod)
        assertEquals(false, connection.instanceFollowRedirects)
        assertTrue(connection.requestBody.toString(Charsets.UTF_8).contains("light.office"))
        assertTrue(connection.disconnected)
    }

    @Test
    fun rejectsOversizedResponseAndDoesNotFollowRedirects() {
        lateinit var connection: RecordingConnection
        val client = JarvisHomeAssistantClient(
            baseEndpoint = "https://ha.example.com",
            accessToken = { "test-token" },
            allowedServices = emptySet(),
            confirmSensitiveWrite = { _, _, _ -> true },
            connectionFactory = { url ->
                RecordingConnection(url, response = "x".repeat(2_000)).also { connection = it }
            },
            maxResponseBytes = 1_024
        )
        assertThrows(IllegalArgumentException::class.java) { client.getState("sensor.office") }
        assertFalse(connection.instanceFollowRedirects)
        assertTrue(connection.disconnected)
    }

    @Test
    fun preservesConfiguredReverseProxyBasePath() {
        lateinit var connection: RecordingConnection
        val client = JarvisHomeAssistantClient(
            baseEndpoint = "https://ha.example.com/homeassistant/",
            accessToken = { "test-token" },
            allowedServices = emptySet(),
            confirmSensitiveWrite = { _, _, _ -> false },
            connectionFactory = { url -> RecordingConnection(url).also { connection = it } }
        )
        client.getState("sensor.office")
        assertEquals("/homeassistant/api/states/sensor.office", connection.url.path)
    }

    private class RecordingConnection(
        url: java.net.URL,
        private val response: String = """{"entity_id":"sensor.office"}"""
    ) : java.net.HttpURLConnection(url) {
        private val request = java.io.ByteArrayOutputStream()
        val requestBody: ByteArray get() = request.toByteArray()
        var disconnected = false
        override fun connect() = Unit
        override fun disconnect() { disconnected = true }
        override fun usingProxy(): Boolean = false
        override fun getOutputStream(): java.io.OutputStream = request
        override fun getInputStream(): java.io.InputStream =
            response.toByteArray(Charsets.UTF_8).inputStream()
        override fun getResponseCode(): Int = 200
    }

}

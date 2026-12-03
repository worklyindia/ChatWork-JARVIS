package com.worklyindia.aivoice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL

class JarvisMcpClientTest {
    private class MockConnection(
        url: URL,
        private val body: String,
        private val status: Int = 200,
        private val zeroLength: Boolean = false
    ) : HttpURLConnection(url) {
        val request = ByteArrayOutputStream()

        override fun connect() = Unit
        override fun disconnect() = Unit
        override fun usingProxy(): Boolean = false
        override fun getOutputStream(): OutputStream = request
        override fun getInputStream(): InputStream = ByteArrayInputStream(body.toByteArray(Charsets.UTF_8))
        override fun getResponseCode(): Int = status
        override fun getHeaderField(name: String): String? =
            if (name.equals("Mcp-Session-Id", ignoreCase = true)) "mock-session" else null
        override fun getContentType(): String = "application/json"
        override fun getContentLengthLong(): Long =
            if (zeroLength) 0L else body.toByteArray(Charsets.UTF_8).size.toLong()
    }

    @Test
    fun initializeNegotiatesProtocolAndSendsInitializedNotification() {
        val connections = mutableListOf<MockConnection>()
        val endpoint = "https://mcp.example.test/mcp"
        val client = JarvisMcpClient(
            trustedServers = setOf(endpoint),
            connectionFactory = { url ->
                val response = if (connections.isEmpty()) {
                    """{"jsonrpc":"2.0","id":1,"result":{"protocolVersion":"2025-03-26"}}"""
                } else ""
                MockConnection(url, response, status = if (connections.isEmpty()) 200 else 204,
                    zeroLength = connections.isNotEmpty()).also(connections::add)
            }
        )

        val initialized = client.initialize(JarvisMcpClient.Server(endpoint, emptySet()))

        assertEquals("2025-03-26", initialized.optString("protocolVersion"))
        assertEquals(2, connections.size)
        assertTrue(connections[0].request.toString("UTF-8").contains("\"method\":\"initialize\""))
        assertTrue(connections[1].request.toString("UTF-8").contains("\"method\":\"notifications/initialized\""))
    }

    @Test
    fun toolsListParsesAllowListedToolSchemaAfterInitialization() {
        val connections = mutableListOf<MockConnection>()
        val endpoint = "https://mcp.example.test/mcp"
        val client = JarvisMcpClient(
            trustedServers = setOf(endpoint),
            connectionFactory = { url ->
                val response = when (connections.size) {
                    0 -> """{"jsonrpc":"2.0","id":1,"result":{"protocolVersion":"2025-03-26"}}"""
                    1 -> ""
                    else -> """{"jsonrpc":"2.0","id":2,"result":{"tools":[{"name":"read_status","description":"Read status","inputSchema":{"type":"object","properties":{},"additionalProperties":false},"annotations":{"readOnlyHint":true}}]}}"""
                }
                val status = if (connections.size == 1) 204 else 200
                MockConnection(url, response, status, zeroLength = connections.size == 1).also(connections::add)
            }
        )
        val server = JarvisMcpClient.Server(endpoint, setOf("read_status"))
        client.initialize(server)

        val tools = client.listTools(server)

        assertEquals(1, tools.size)
        assertEquals("read_status", tools.single().name)
        assertTrue(tools.single().readOnlyHint)
        assertTrue(connections.last().request.toString("UTF-8").contains("\"method\":\"tools/list\""))
    }

    @Test(expected = IllegalArgumentException::class)
    fun unauthorizedMcpServerIsRejected() {
        val endpoint = "https://mcp.example.test/mcp"
        val client = JarvisMcpClient(
            trustedServers = setOf(endpoint),
            connectionFactory = { url -> MockConnection(url, "unauthorized", status = 401) }
        )
        client.initialize(JarvisMcpClient.Server(endpoint, emptySet()))
    }

    @Test(expected = IllegalArgumentException::class)
    fun mismatchedJsonRpcResponseIdIsRejected() {
        val endpoint = "https://mcp.example.test/mcp"
        val client = JarvisMcpClient(
            trustedServers = setOf(endpoint),
            connectionFactory = { url ->
                MockConnection(
                    url,
                    """{"jsonrpc":"2.0","id":999,"result":{"protocolVersion":"2025-03-26"}}"""
                )
            }
        )
        client.initialize(JarvisMcpClient.Server(endpoint, emptySet()))
    }

    @Test(expected = IllegalArgumentException::class)
    fun redirectsAreRejectedByTheMcpTransport() {
        val endpoint = "https://mcp.example.test/mcp"
        val client = JarvisMcpClient(
            trustedServers = setOf(endpoint),
            connectionFactory = { url -> MockConnection(url, "", status = 302, zeroLength = true) }
        )
        client.initialize(JarvisMcpClient.Server(endpoint, emptySet()))
    }
}

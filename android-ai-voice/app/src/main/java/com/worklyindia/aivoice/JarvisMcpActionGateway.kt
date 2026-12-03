package com.worklyindia.aivoice

import android.content.Context
import org.json.JSONObject
import java.io.IOException
import java.net.SocketTimeoutException

/**
 * Production MCP gateway for trusted PC and other external MCP servers.
 *
 * It refreshes OAuth credentials through JarvisMcpServerStore's token callback,
 * reconnects/re-discovers tools before each invocation, validates tool schemas,
 * and requires an explicit approval for every non-read-only or destructive tool.
 * Uncertain write calls are NEVER automatically retried.
 */
class JarvisMcpActionGateway(private val context: Context) {
    data class ConnectionReport(
        val endpoint: String,
        val protocolVersion: String,
        val tools: List<JarvisMcpClient.Tool>
    )

    data class InvocationReport(
        val endpoint: String,
        val toolName: String,
        val readOnly: Boolean,
        val output: List<String>
    )

    fun connectAndDiscover(endpoint: String): ConnectionReport {
        val entry = trustedEntry(endpoint)
        val client = createClient()
        val server = JarvisMcpClient.Server(entry.endpoint, entry.allowedTools)
        val initialized = client.initialize(server)
        val tools = client.listTools(server)
        val missing = entry.allowedTools - tools.map { it.name }.toSet()
        require(missing.isEmpty()) {
            "Trusted allow-list contains tools not advertised by the PC/MCP server: ${missing.joinToString()}."
        }
        JarvisMcpServerStore.cacheTools(context, entry.endpoint, tools)
        return ConnectionReport(entry.endpoint, initialized.optString("protocolVersion"), tools)
    }

    fun invoke(
        endpoint: String,
        toolName: String,
        arguments: JSONObject,
        confirmWrite: (endpoint: String, tool: JarvisMcpClient.Tool, exactArguments: JSONObject) -> Boolean
    ): InvocationReport {
        val entry = trustedEntry(endpoint)
        require(toolName in entry.allowedTools) { "MCP tool is not explicitly allow-listed." }
        val server = JarvisMcpClient.Server(entry.endpoint, entry.allowedTools)
        val client = createClient()
        // A fresh initialize + tools/list also refreshes the Streamable HTTP session.
        client.initialize(server)
        val tool = client.listTools(server).firstOrNull { it.name == toolName }
            ?: error("The trusted server no longer advertises '$toolName'.")
        val needsApproval = JarvisAdvancedCorePolicy.remoteToolRequiresApproval(
            tool.name, tool.readOnlyHint, tool.destructiveHint
        )
        val safeArguments = JSONObject(arguments.toString())
        if (needsApproval) {
            require(confirmWrite(entry.endpoint, tool, JSONObject(safeArguments.toString()))) {
                "User declined or did not confirm this exact MCP write."
            }
        }
        val result = try {
            client.callTool(server, toolName, safeArguments)
        } catch (failure: Exception) {
            // A read-only query is safe to retry after a new session. A write may
            // have reached the PC before the transport failed, so never replay it.
            if (!JarvisAdvancedCorePolicy.isTrustedRemoteReadOnlyTool(
                    tool.name, tool.readOnlyHint, tool.destructiveHint
                ) || !isTransient(failure)) throw failure
            val reconnected = createClient()
            reconnected.initialize(server)
            val refreshed = reconnected.listTools(server).firstOrNull { it.name == toolName }
                ?: throw IllegalStateException("Tool disappeared after MCP reconnect.", failure)
            require(JarvisAdvancedCorePolicy.isTrustedRemoteReadOnlyTool(
                refreshed.name, refreshed.readOnlyHint, refreshed.destructiveHint
            )) {
                "MCP tool permissions changed during reconnect; refusing retry."
            }
            reconnected.callTool(server, toolName, safeArguments)
        }
        require(!result.isError) { "MCP server reported a tool execution error: ${result.text.joinToString(" ").take(500)}" }
        return InvocationReport(entry.endpoint, toolName, tool.readOnlyHint, result.text)
    }

    private fun trustedEntry(endpoint: String): JarvisMcpServerStore.Entry {
        val normalized = endpoint.trim().trimEnd('/')
        require(normalized.startsWith("https://", true)) { "PC MCP server must use HTTPS." }
        return JarvisMcpServerStore.list(context).singleOrNull { it.endpoint.equals(normalized, ignoreCase = true) }
            ?: error("Pair this PC MCP endpoint in JARVIS MCP Connections before using it.")
    }

    private fun createClient() = JarvisMcpClient(
        trustedServers = JarvisMcpServerStore.trustedEndpoints(context),
        authorizationHeader = { endpoint -> JarvisMcpServerStore.authorizationHeader(context, endpoint) }
    )

    private fun isTransient(error: Throwable): Boolean {
        var current: Throwable? = error
        while (current != null) {
            if (current is IOException || current is SocketTimeoutException) return true
            val message = current.message.orEmpty().lowercase()
            if (listOf("http 502", "http 503", "http 504", "connection reset", "temporarily unavailable")
                    .any(message::contains)) return true
            current = current.cause
        }
        return false
    }
}

/**
 * Explicit PC pairing facade. The PC must run its own trusted MCP server;
 * Android does not silently enable remote desktop or shell access.
 */
class JarvisPcMcpPairing(private val context: Context) {
    fun pair(endpoint: String, allowedTools: Set<String>, bearerToken: String? = null): JarvisMcpActionGateway.ConnectionReport {
        require(endpoint.startsWith("https://", true)) { "Use a trusted HTTPS PC MCP endpoint." }
        require(allowedTools.isNotEmpty() && allowedTools.size <= 100) {
            "Select at least one explicitly approved PC tool."
        }
        JarvisMcpServerStore.save(context, endpoint, allowedTools, bearerToken)
        return JarvisMcpActionGateway(context).connectAndDiscover(endpoint)
    }

    fun disconnect(endpoint: String): Boolean = JarvisMcpServerStore.remove(context, endpoint)
}

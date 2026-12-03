package com.worklyindia.aivoice

import org.json.JSONObject
import java.security.MessageDigest

/**
 * Bridges explicitly approved MCP tools into the local skill registry.
 *
 * Risk is assigned locally, never inferred from remote tool descriptions.
 * Every MCP tool must have a local verifier before it can be registered.
 */
class JarvisMcpSkillBridge(
    private val client: JarvisMcpClient,
    private val registry: JarvisSkillRegistry,
    private val handlers: JarvisSkillHandlerRegistry
) {
    fun interface LocalVerifier {
        fun verify(input: String, mcpResult: JarvisMcpClient.CallResult): JarvisSkillHandlerRegistry.Evidence
    }

    fun register(
        server: JarvisMcpClient.Server,
        tool: JarvisMcpClient.Tool,
        localRisk: JarvisSkillRisk,
        requiredCapabilities: Set<String>,
        verifier: LocalVerifier
    ): String {
        require(tool.name in server.allowedTools) { "MCP tool must be explicitly allow-listed by the user." }
        val digest = MessageDigest.getInstance("SHA-256")
            .digest((server.endpoint + "\u0000" + tool.name).toByteArray(Charsets.UTF_8))
            .take(12)
            .joinToString("") { "%02x".format(it) }
        val skillId = "mcp.$digest"
        registry.register(
            JarvisSkillDescriptor(
                id = skillId,
                version = 1,
                description = ("MCP " + tool.name + ": " + tool.description).take(500),
                requiredCapabilities = requiredCapabilities,
                risk = localRisk,
                requiresConfirmation = localRisk == JarvisSkillRisk.SENSITIVE || localRisk == JarvisSkillRisk.IRREVERSIBLE
            )
        )
        handlers.bind(skillId, object : JarvisSkillHandlerRegistry.Handler {
            private val lastResult = ThreadLocal<JarvisMcpClient.CallResult?>()

            override fun execute(input: String, idempotencyKey: String): JarvisSkillHandlerRegistry.Execution {
                val args = runCatching { JSONObject(input) }
                    .getOrElse { return JarvisSkillHandlerRegistry.Execution(false, "MCP skill input must be a JSON object.") }
                val result = client.callTool(server, tool.name, args, cancellationId = idempotencyKey)
                lastResult.set(result)
                return JarvisSkillHandlerRegistry.Execution(
                    accepted = !result.isError,
                    detail = result.text.joinToString("\n").take(700),
                    sideEffectMayHaveOccurred = result.isError &&
                        (localRisk == JarvisSkillRisk.SENSITIVE || localRisk == JarvisSkillRisk.IRREVERSIBLE)
                )
            }

            override fun verify(input: String, execution: JarvisSkillHandlerRegistry.Execution): JarvisSkillHandlerRegistry.Evidence {
                val result = lastResult.get()
                    ?: return JarvisSkillHandlerRegistry.Evidence(false, "MCP tool returned no result to verify.")
                lastResult.remove()
                if (result.isError) return JarvisSkillHandlerRegistry.Evidence(false, "MCP server reported a tool error.")
                return verifier.verify(input, result)
            }
        })
        return skillId
    }
}

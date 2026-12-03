package com.worklyindia.aivoice

import android.app.Activity
import android.app.AlertDialog
import android.os.Bundle
import android.widget.TextView
import org.json.JSONObject

/** One-shot human approval surface for non-read-only MCP tools. */
class JarvisMcpWriteConfirmationActivity : Activity() {
    private lateinit var status: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        status = TextView(this).apply {
            textSize = 16f
            setPadding(28, 36, 28, 36)
            text = "Review the requested external action."
        }
        setContentView(status)

        val endpoint = intent.getStringExtra(EXTRA_ENDPOINT).orEmpty()
        val tool = intent.getStringExtra(EXTRA_TOOL).orEmpty()
        val rawArgs = intent.getStringExtra(EXTRA_ARGUMENTS).orEmpty()
        val args = runCatching { JSONObject(rawArgs) }.getOrNull()
        if (!endpoint.startsWith("https://", true) || tool.isBlank() ||
            tool.length > 128 || args == null || rawArgs.length > 32_000
        ) {
            status.text = "Invalid MCP approval request. Nothing was executed."
            return
        }
        val entry = JarvisMcpServerStore.list(this).firstOrNull { it.endpoint == endpoint }
        if (entry == null || tool !in entry.allowedTools) {
            status.text = "MCP server/tool is no longer trusted. Nothing was executed."
            return
        }

        AlertDialog.Builder(this)
            .setTitle("Approve external PC action?")
            .setMessage(
                "Server: $endpoint\nTool: $tool\n\nExact arguments:\n" +
                    args.toString(2).take(5_000) +
                    "\n\nOnly approve if you recognize this action. The server response will be treated as untrusted data."
            )
            .setNegativeButton("Cancel") { _, _ ->
                status.text = "Cancelled. No external action was executed."
            }
            .setPositiveButton("Approve once and execute") { _, _ -> executeApproved(endpoint, tool, args) }
            .setOnCancelListener { status.text = "Cancelled. No external action was executed." }
            .show()
    }

    private fun executeApproved(endpoint: String, tool: String, args: JSONObject) {
        status.text = "Executing approved MCP action…"
        Thread({
            val result = runCatching {
                JarvisMcpActionGateway(applicationContext).invoke(endpoint, tool, args) { _, _, _ -> true }
            }
            runOnUiThread {
                status.text = result.fold(
                    { report ->
                        "MCP response received. Tool: ${report.toolName}\n" +
                            report.output.joinToString("\n").take(5_000)
                    },
                    { "MCP action failed or its outcome is uncertain: " + (it.message ?: "Unknown error") +
                        "\nDo not repeat automatically. Check the PC/server state first." }
                )
            }
        }, "JARVIS-mcp-approved-write").start()
    }

    companion object {
        const val EXTRA_ENDPOINT = "jarvis_mcp_endpoint"
        const val EXTRA_TOOL = "jarvis_mcp_tool"
        const val EXTRA_ARGUMENTS = "jarvis_mcp_arguments"
    }
}

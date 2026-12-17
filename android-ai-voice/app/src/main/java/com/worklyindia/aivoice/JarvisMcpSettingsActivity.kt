package com.worklyindia.aivoice

import android.app.Activity
import android.app.AlertDialog
import android.os.Bundle
import android.content.Intent
import android.net.Uri
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.json.JSONObject
import java.util.Locale

/** User-controlled HTTPS MCP trust, bearer token storage, discovery and allow-list UI. */
class JarvisMcpSettingsActivity : Activity() {
    private lateinit var endpointInput: EditText
    private lateinit var toolsInput: EditText
    private lateinit var tokenInput: EditText
    private lateinit var oauthAuthorizationInput: EditText
    private lateinit var oauthTokenEndpointInput: EditText
    private lateinit var oauthClientIdInput: EditText
    private lateinit var oauthScopeInput: EditText
    private lateinit var status: TextView
    private lateinit var serverList: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val dark = ChatWorkTheme.isDark(this)
        val ink = if (dark) 0xFFF1F4F7.toInt() else 0xFF1D2935.toInt()
        val muted = if (dark) 0xFFB6C2D2.toInt() else 0xFF65748B.toInt()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(18))
            setBackgroundColor(if (dark) 0xFF0E1013.toInt() else 0xFFF2F2EF.toInt())
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(12))
        }
        header.addView(TextView(this).apply {
            text = "‹"
            textSize = 34f
            gravity = android.view.Gravity.CENTER
            setTextColor(ink)
            contentDescription = "Back"
            setOnClickListener { finish() }
        }, LinearLayout.LayoutParams(dp(46), dp(48)))
        header.addView(TextView(this).apply {
            text = "MCP Connections"
            textSize = 21f
            typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
            setTextColor(ink)
        }, LinearLayout.LayoutParams(0, -2, 1f))
        root.addView(header)

        endpointInput = field("HTTPS server endpoint, e.g. https://mcp.example.com/mcp", ink, muted, dark)
        toolsInput = field("Allowed tool names, comma separated", ink, muted, dark)
        tokenInput = field("Optional bearer token (encrypted with Android Keystore)", ink, muted, dark, true)
        root.addView(endpointInput, fieldParams())
        root.addView(toolsInput, fieldParams())
        root.addView(tokenInput, fieldParams())
        oauthAuthorizationInput = field("OAuth authorization endpoint (HTTPS)", ink, muted, dark)
        oauthTokenEndpointInput = field("OAuth token endpoint (HTTPS)", ink, muted, dark)
        oauthClientIdInput = field("OAuth public client ID", ink, muted, dark)
        oauthScopeInput = field("OAuth scopes (space separated)", ink, muted, dark)
        root.addView(oauthAuthorizationInput, fieldParams())
        root.addView(oauthTokenEndpointInput, fieldParams())
        root.addView(oauthClientIdInput, fieldParams())
        root.addView(oauthScopeInput, fieldParams())
        root.addView(button("Connect with OAuth (PKCE)") { startOAuth() }, JarvisUiStyle.buttonParams(this))
        root.addView(button("Save server and test connection") { saveAndTest() }, JarvisUiStyle.buttonParams(this))
        root.addView(button("Pair trusted PC MCP server") { pairPcServer() }, JarvisUiStyle.buttonParams(this))
        root.addView(button("Refresh saved servers") { refreshServers() }, JarvisUiStyle.buttonParams(this))
        status = TextView(this).apply { textSize = 13f; setTextColor(muted); setPadding(0, dp(8), 0, dp(8)) }
        root.addView(status)
        serverList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(serverList)
        setContentView(JarvisUiStyle.scrollView(this, root))
        refreshServers()
    }

    private fun field(hintText: String, ink: Int, muted: Int, dark: Boolean, secret: Boolean = false) = EditText(this).apply {
        hint = hintText
        textSize = 14f
        if (secret) inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
        else inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_URI
        setSingleLine(!secret)
        setTextColor(ink)
        setHintTextColor(muted)
        background = android.graphics.drawable.GradientDrawable().apply {
            cornerRadius = dp(12).toFloat()
            setColor(if (dark) 0xFF171A1F.toInt() else 0xFFFFFFFF.toInt())
            setStroke(dp(1), if (dark) 0xFF343A44.toInt() else 0xFFD8DAD4.toInt())
        }
        setPadding(dp(14), dp(8), dp(14), dp(8))
    }

    private fun fieldParams() = LinearLayout.LayoutParams(-1, dp(52)).apply { bottomMargin = dp(9) }

    private fun button(label: String, action: () -> Unit) = JarvisUiStyle.styleButton(this, Button(this).apply {
        text = label
        setOnClickListener { action() }
    })

    private fun dp(value: Int): Int = JarvisUiStyle.dp(this, value)

    private fun saveAndTest() {
        val endpoint = endpointInput.text.toString().trim()
        val allowed = toolsInput.text.toString().split(',').map { it.trim() }.filter { it.isNotBlank() }.toSet()
        val token = tokenInput.text.toString().trim().takeIf { it.isNotBlank() }
        try {
            JarvisMcpServerStore.save(this, endpoint, allowed, token)
            tokenInput.text?.clear()
            refreshServers()
            status.text = "Saved trusted endpoint. Testing MCP initialize and tools/list…"
            Thread {
                val result = runCatching {
                    val client = client()
                    val server = JarvisMcpClient.Server(endpoint, allowed)
                    val initialized = client.initialize(server)
                    val discovered = client.listTools(server)
                    JarvisMcpServerStore.cacheTools(this, endpoint, discovered)
                    val missing = allowed - discovered.map { it.name }.toSet()
                    require(missing.isEmpty()) { "Allow-listed tools were not advertised: ${missing.joinToString()}" }
                    "Connected · protocol ${initialized.optString("protocolVersion")}\nDiscovered: " +
                        discovered.joinToString { it.name + if (it.readOnlyHint) " (read-only)" else " (not auto-runnable)" } +
                        "\nAllow-listed: ${allowed.joinToString()}"
                }
                runOnUiThread {
                    status.text = result.getOrElse { "Connection failed: ${it.message ?: it.javaClass.simpleName}" }
                    refreshServers()
                    Toast.makeText(this, status.text, Toast.LENGTH_LONG).show()
                }
            }.start()
        } catch (error: Exception) {
            status.text = error.message ?: "Invalid MCP server settings."
        }
    }

    private fun pairPcServer() {
        val endpoint = endpointInput.text.toString().trim()
        val allowed = toolsInput.text.toString().split(',').map { it.trim() }.filter { it.isNotBlank() }.toSet()
        val token = tokenInput.text.toString().trim().takeIf { it.isNotBlank() }
        status.text = "Saving trusted PC MCP pairing and reconnecting…"
        Thread {
            val result = runCatching {
                JarvisPcMcpPairing(this).pair(endpoint, allowed, token)
            }
            runOnUiThread {
                result.fold(
                    onSuccess = { report ->
                        tokenInput.text?.clear()
                        status.text = "PC MCP paired · protocol ${report.protocolVersion}\nDiscovered tools: " +
                            report.tools.joinToString { it.name + if (it.readOnlyHint) " (read-only)" else " (approval required)" }
                        refreshServers()
                    },
                    onFailure = { status.text = "PC pairing failed: " + (it.message ?: "Unknown connection error") }
                )
            }
        }.start()
    }

    private fun startOAuth() {
        val endpoint = endpointInput.text.toString().trim()
        if (endpoint !in JarvisMcpServerStore.trustedEndpoints(this)) {
            status.text = "Save the trusted MCP server first, then connect OAuth."
            return
        }
        try {
            val url = JarvisMcpOAuthPkce.begin(
                this,
                endpoint,
                oauthAuthorizationInput.text.toString().trim(),
                oauthTokenEndpointInput.text.toString().trim(),
                oauthClientIdInput.text.toString().trim(),
                oauthScopeInput.text.toString().trim()
            )
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
            status.text = "OAuth browser opened. Complete sign-in there; return to ChatWork after approval."
        } catch (error: Exception) {
            status.text = "Could not start OAuth: ${error.message ?: "Invalid OAuth settings."}"
        }
    }

    private fun client() = JarvisMcpClient(
        trustedServers = JarvisMcpServerStore.trustedEndpoints(this),
        authorizationHeader = { endpoint -> JarvisMcpServerStore.authorizationHeader(this, endpoint) }
    )

    private fun runMcpToolOnce(entry: JarvisMcpServerStore.Entry, toolName: String, arguments: JSONObject) {
        status.text = "Running MCP tool $toolName…"
        Thread {
            val result = runCatching {
                val server = JarvisMcpClient.Server(entry.endpoint, entry.allowedTools)
                val mcp = client()
                mcp.initialize(server)
                val response = mcp.callTool(server, toolName, arguments)
                require(!response.isError) { "MCP server reported a tool error." }
                response.text.joinToString("\n").ifBlank { "MCP tool returned no text content." }.take(5000)
            }
            runOnUiThread {
                status.text = result.getOrElse { "MCP tool failed: ${it.message ?: it.javaClass.simpleName}" } +
                    "\n\nServer response only; verify remote state before assuming a write completed."
            }
        }.start()
    }

    private fun refreshServers() {
        serverList.removeAllViews()
        val entries = JarvisMcpServerStore.list(this)
        if (entries.isEmpty()) {
            serverList.addView(TextView(this).apply { text = "No MCP servers trusted yet."; setTextColor(if (ChatWorkTheme.isDark(this@JarvisMcpSettingsActivity)) 0xFFB6C2D2.toInt() else 0xFF65748B.toInt()); textSize = 14f })
            return
        }
        entries.forEach { entry ->
            val row = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            row.addView(TextView(this).apply {
                text = entry.endpoint + "\nAllowed: " + entry.allowedTools.sorted().joinToString() +
                    "\nBearer credential: " + (if (entry.hasCredential) "stored encrypted" else "not configured") +
                    "\nOAuth token: " + (if (JarvisMcpOAuthPkce.hasStoredAccessToken(this@JarvisMcpSettingsActivity, entry.endpoint)) "stored encrypted" else "not connected")
                textSize = 13f
            })
            val cached = JarvisMcpServerStore.cachedTools(this, entry.endpoint)
                .filter { it.name in entry.allowedTools }
            if (cached.isNotEmpty()) {
                row.addView(TextView(this).apply {
                    text = "Available allow-listed tools:"
                    textSize = 14f
                })
                cached.forEach { tool ->
                    row.addView(TextView(this).apply {
                        text = tool.name + if (tool.readOnlyHint && !tool.destructiveHint) {
                            " · server advertises read-only"
                        } else {
                            " · may modify remote data"
                        } + "\n" + tool.description
                        textSize = 12f
                    })
                    row.addView(button("Run ${tool.name} once…") {
                        val arguments = EditText(this).apply {
                            hint = "JSON arguments, e.g. {}"
                            setSingleLine(false)
                            minLines = 3
                            setText("{}")
                        }
                        AlertDialog.Builder(this)
                            .setTitle("Arguments for ${tool.name}")
                            .setView(arguments)
                            .setNegativeButton("Cancel", null)
                            .setPositiveButton("Review action") { _, _ ->
                                val raw = arguments.text.toString().trim()
                                val parsed = runCatching { JSONObject(raw) }.getOrNull()
                                if (parsed == null) {
                                    status.text = "Tool arguments must be a valid JSON object."
                                } else {
                                    val write = !tool.readOnlyHint || tool.destructiveHint
                                    AlertDialog.Builder(this)
                                        .setTitle(if (write) "Approve MCP write tool?" else "Run MCP tool?")
                                        .setMessage(
                                            "Server: ${entry.endpoint}\nTool: ${tool.name}\n" +
                                                (if (write) "This tool may change or delete remote data. " else "This tool is marked read-only by the server. ") +
                                                "Review the arguments carefully. JARVIS will run it only once after your approval.\n\n" +
                                                parsed.toString().take(1800)
                                        )
                                        .setNegativeButton("Cancel", null)
                                        .setPositiveButton("Approve once") { _, _ ->
                                            runMcpToolOnce(entry, tool.name, parsed)
                                        }.show()
                                }
                            }.show()
                    })
                }
            }
            row.addView(button("Test connection") {
                status.text = "Testing ${entry.endpoint}…"
                Thread {
                    val result = runCatching {
                        val server = JarvisMcpClient.Server(entry.endpoint, entry.allowedTools)
                        val mcp = client()
                        val init = mcp.initialize(server)
                        val tools = mcp.listTools(server)
                        JarvisMcpServerStore.cacheTools(this, entry.endpoint, tools)
                        "Connected · ${init.optString("protocolVersion")} · ${tools.size} tools advertised"
                    }
                    runOnUiThread { status.text = result.getOrElse { "MCP test failed: ${it.message}" } }
                }.start()
            })
            row.addView(button("Remove saved bearer credential") {
                if (JarvisMcpServerStore.removeCredential(this, entry.endpoint)) {
                    refreshServers()
                    status.text = "Encrypted bearer credential removed."
                } else status.text = "No saved credential to remove."
            })
            row.addView(button("Remove trusted server") {
                AlertDialog.Builder(this)
                    .setTitle("Remove MCP server?")
                    .setMessage("This removes its trust entry and encrypted bearer credential.")
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Remove") { _, _ ->
                        JarvisMcpServerStore.remove(this, entry.endpoint)
                        JarvisMcpOAuthPkce.clear(this, entry.endpoint)
                        refreshServers()
                        status.text = "MCP server removed."
                    }.show()
            })
            serverList.addView(row)
        }
    }
}

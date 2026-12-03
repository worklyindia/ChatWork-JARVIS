package com.worklyindia.aivoice

import android.app.Activity
import android.net.Uri
import android.os.Bundle
import android.widget.TextView

/** Receives the one-time PKCE redirect and exchanges its code off the UI thread. */
class JarvisMcpOAuthCallbackActivity : Activity() {
    private lateinit var status: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        status = TextView(this).apply {
            textSize = 16f
            setPadding(32, 48, 32, 32)
            text = "Completing secure MCP sign-in…"
        }
        setContentView(status)
        handleCallback(intent?.data)
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleCallback(intent.data)
    }

    private fun handleCallback(uri: Uri?) {
        if (uri == null || uri.scheme != "chatwork" || uri.host != "oauth" || uri.path != "/mcp") {
            status.text = "Invalid OAuth callback. Return to JARVIS MCP Connections and try again."
            return
        }
        val state = uri.getQueryParameter("state").orEmpty()
        val pending = runCatching { JarvisMcpOAuthPkce.consumePending(this, state) }.getOrNull()
        if (pending == null) {
            status.text = "OAuth state did not match. Sign-in was rejected; start again from MCP Connections."
            return
        }
        val oauthError = uri.getQueryParameter("error")
        if (!oauthError.isNullOrBlank()) {
            status.text = "OAuth provider denied sign-in: ${oauthError.take(180)}"
            return
        }
        val code = uri.getQueryParameter("code").orEmpty()
        if (pending.serverEndpoint !in JarvisMcpServerStore.trustedEndpoints(this)) {
            status.text = "The MCP server is no longer trusted. Sign-in was not saved."
            return
        }
        status.text = "Exchanging authorization code securely…"
        Thread {
            val result = runCatching {
                JarvisMcpOAuthPkce.exchangeCode(this, pending, code)
                require(JarvisMcpOAuthPkce.accessToken(this, pending.serverEndpoint) != null) {
                    "OAuth access token was not available after exchange."
                }
                "MCP OAuth connected. Access and refresh tokens are encrypted on this device."
            }
            runOnUiThread {
                status.text = result.getOrElse { "OAuth connection failed: ${it.message ?: "Unknown token exchange error"}" }
            }
        }.start()
    }
}

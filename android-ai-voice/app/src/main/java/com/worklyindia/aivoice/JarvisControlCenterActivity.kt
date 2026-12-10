package com.worklyindia.aivoice

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * Read-only JARVIS Control Center.
 *
 * It reports real locally observable configuration/readiness, never claims remote
 * devices are online without a live check, and links to the existing setup screens.
 */
class JarvisControlCenterActivity : Activity() {
    private lateinit var root: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(20), dp(20), dp(24))
        }
        root.addView(TextView(this).apply {
            text = "JARVIS Control Center"
            textSize = 25f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        })
        root.addView(TextView(this).apply {
            text = "Live local readiness and setup shortcuts. A configured connector does not mean its remote device is currently reachable."
            textSize = 13f
            setPadding(0, dp(8), 0, dp(14))
        })
        val scroll = ScrollView(this).apply { isFillViewport = true; clipToPadding = false; addView(root) }
        setContentView(scroll)
        render()
    }

    override fun onResume() {
        super.onResume()
        if (::root.isInitialized) render()
    }

    private fun render() {
        if (root.childCount > 2) root.removeViews(2, root.childCount - 2)

        val providers = runCatching { JarvisApiStore.entries(this) }.getOrDefault(emptyList())
        val mcpServers = runCatching { JarvisMcpServerStore.list(this) }.getOrDefault(emptyList())
        val memoryCount = runCatching { JarvisVoiceMemory.allItems(this).size }.getOrDefault(0)
        val personalLearning = runCatching { JarvisPersonalLearning.isEnabled(this) }.getOrDefault(false)
        val accessibility = runCatching { ChatWorkMobileControlService.enabled(this) }.getOrDefault(false)
        val homeAssistant = runCatching { JarvisHomeAssistantStore.isConfigured(this) }.getOrDefault(false)
        val supervisor = runCatching { JarvisBackgroundSupervisor.isEnabled(this) }.getOrDefault(false)
        val lastModel = runCatching {
            listOfNotNull(JarvisApiStore.lastUsedProvider(this), JarvisApiStore.lastUsedModel(this))
                .joinToString(" · ")
        }.getOrDefault("").ifBlank { "No successful cloud provider recorded yet" }
        val taskReport = runCatching { JarvisAgentTeamManager.statusReport(this) }.getOrDefault("Task status unavailable")

        card("1 · Unified Brain", "${providers.size} configured AI provider(s)", "Last successful route: $lastModel. Routing is task-aware; configured providers still require working credentials and network.", "AI provider settings", JarvisApiManagerActivity::class.java)
        card("2 · Goal-Based Autonomous Agent", "Agent team planner available", taskReport.take(700), "Agent teams", JarvisAgentTeamActivity::class.java)
        card("3 · Long-Term Personal Memory", "$memoryCount saved memory item(s) · Personal learning ${if (personalLearning) "ON" else "OFF"}", "Memory retrieval remains local unless the separate AI-context sharing consent is enabled.", "Memory and learning settings", AssistantToolsActivity::class.java)
        card("4 · Visual Intelligence", "Screen accessibility ${if (accessibility) "enabled" else "not enabled"}", "Screen tree/OCR features need the Android accessibility service. OCR language/model accuracy must be checked on the target device.", "Vision tools", JarvisAiVisionActivity::class.java)
        card("5 · Universal Device Network", "Home Assistant: ${if (homeAssistant) "configured" else "not configured"} · MCP: ${mcpServers.size} trusted server(s)", "PC/Smart Home status is not assumed online until a live connection test succeeds.", "Device connections", JarvisMcpSettingsActivity::class.java)
        card("6 · Security Guardian", "Local MCP approval policy active", "Remote tool annotations are untrusted. Only narrowly allow-listed status tools can be auto-read; other remote calls require approval.", "Permissions and trust", JarvisPermissionSetupActivity::class.java)
        card("7 · Workflow Intelligence", "Multi-app orchestrator and task checkpoints available", "Actions must be allow-listed, confirmed when sensitive, and independently verified before a task step is complete.", "Workflow and tasks", ChatWorkAgentActivity::class.java)
        card("8 · Self-Healing Engine", "Conservative recovery policy available", "Recovers reclaimable runtime state and pauses uncertain side effects instead of blindly replaying them.", "Recovery and task controls", AssistantToolsActivity::class.java)
        card("9 · Natural Conversation Engine", "ChatWork voice interface available", "Voice, wake-word and barge-in behavior depends on Android role, microphone permission and device audio hardware.", "Voice interface", VoiceActivity::class.java)
        card("10 · Personal Digital Twin", "Personal learning ${if (personalLearning) "enabled" else "disabled"}", "Learns coarse usage patterns and explicit preferences; raw transcripts, contacts and passwords are not stored by this learning module.", "Personal learning controls", AssistantToolsActivity::class.java)
        card("11 · Background Supervisor", if (supervisor) "Supervisor enabled" else "Supervisor disabled", "A periodic worker can pause stale task journals and notify you; Android battery policies may delay background work.", "Background task controls", AssistantToolsActivity::class.java)
        card("12 · Research & Knowledge Agent", "${providers.size} AI provider(s) configured · local document retrieval available", "Freshness requests use the research route when available. Verify citations and current source access for each research task.", "Research and AI setup", JarvisApiManagerActivity::class.java)
        card("13 · Download Manager", "Prism-inspired downloads inside ChatWork", "Manage HTTP/FTP, supported HLS/DASH, torrent, video/audio, batch links, scheduled jobs, history and links shared from other apps.", "Open Download Manager", JarvisPrismDownloadActivity::class.java)

        root.addView(JarvisUiStyle.styleButton(this, Button(this).apply {
            text = "Home Assistant settings"
            setOnClickListener { open(JarvisHomeAssistantSettingsActivity::class.java) }
        }), JarvisUiStyle.buttonParams(this))
        root.addView(JarvisUiStyle.styleButton(this, Button(this).apply {
            text = "Back"
            setOnClickListener { finish() }
        }), JarvisUiStyle.buttonParams(this))
    }

    private fun card(title: String, status: String, detail: String, action: String, target: Class<out Activity>) {
        val block = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(10), dp(12), dp(10))
            JarvisUiStyle.applyCardBackground(this@JarvisControlCenterActivity, this)
        }
        block.addView(TextView(this).apply {
            text = title
            textSize = 17f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        })
        block.addView(TextView(this).apply {
            text = status
            textSize = 14f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setPadding(0, dp(5), 0, dp(4))
        })
        block.addView(TextView(this).apply {
            text = detail
            textSize = 14f
            setLineSpacing(dp(2).toFloat(), 1f)
        })
        block.addView(JarvisUiStyle.styleButton(this, Button(this).apply {
            text = action
            setOnClickListener { open(target) }
        }), JarvisUiStyle.buttonParams(this))
        root.addView(block, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(10) })
    }

    private fun open(target: Class<out Activity>) {
        runCatching { startActivity(Intent(this, target)) }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}

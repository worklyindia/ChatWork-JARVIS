package com.worklyindia.aivoice

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.text.DateFormat
import java.util.Date
import java.util.UUID
import java.util.concurrent.Executors

/**
 * Offline task-planning foundation plus a small, explicit allowlist of reversible
 * Android navigation actions. Never executes free-form model output.
 */
class ChatWorkAgentActivity : Activity() {
    private val prefs by lazy { getSharedPreferences("chatwork_agent_audit", MODE_PRIVATE) }
    private lateinit var content: LinearLayout
    private var pendingGoal = ""
    private var pendingSteps: List<String> = emptyList()
    private val plannerExecutor = Executors.newSingleThreadExecutor()
    @Volatile private var plannerRunning = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(JarvisUiStyle.dp(this@ChatWorkAgentActivity, 20), JarvisUiStyle.dp(this@ChatWorkAgentActivity, 20), JarvisUiStyle.dp(this@ChatWorkAgentActivity, 20), JarvisUiStyle.dp(this@ChatWorkAgentActivity, 24))
        }
        root.addView(TextView(this).apply { text = "AI Agent"; textSize = 24f })
        root.addView(JarvisUiStyle.styleButton(this, Button(this).apply {
            text = "JARVIS Control Center · 12 Systems"
            setOnClickListener {
                startActivity(Intent(this@ChatWorkAgentActivity, JarvisControlCenterActivity::class.java))
            }
        }), JarvisUiStyle.buttonParams(this))
        root.addView(JarvisUiStyle.styleBody(this, TextView(this).apply {
            text = "Create an offline task plan or choose a supported phone action. Every action is previewed and requires your confirmation."
            setPadding(0, JarvisUiStyle.dp(this@ChatWorkAgentActivity, 12), 0, JarvisUiStyle.dp(this@ChatWorkAgentActivity, 16))
        }))
        val goal = EditText(this).apply {
            hint = "What would you like the agent to plan?"
            minLines = 2
            maxLines = 4
            textSize = 16f
        }
        root.addView(goal, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = JarvisUiStyle.dp(this@ChatWorkAgentActivity, 8) })

        val buttons = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        fun addAction(label: String, action: () -> Unit) {
            buttons.addView(JarvisUiStyle.styleButton(this, Button(this).apply {
                text = label
                setOnClickListener { action() }
            }), JarvisUiStyle.buttonParams(this))
        }
        addAction("Create plan") { createPlan(goal.text.toString()) }
        addAction("Advanced Task Mode") { runAdvancedTask(goal.text.toString()) }
        addAction("Check phone capabilities") { showCapabilityReport() }
        addAction("Learn & manage permissions") { startActivity(Intent(this, JarvisPermissionSetupActivity::class.java)) }
        addAction("What can JARVIS do?") { showCapabilityReport() }
        addAction("E5 Semantic Memory diagnostics") { showSemanticDiagnostics() }
        addAction("Task progress") {
            content.removeAllViews()
            content.addView(JarvisUiStyle.styleBody(this, TextView(this).apply {
                text = JarvisAgentTeamManager.statusReport(this@ChatWorkAgentActivity)
                setPadding(0, JarvisUiStyle.dp(this@ChatWorkAgentActivity, 16), 0, JarvisUiStyle.dp(this@ChatWorkAgentActivity, 16))
            }))
        }
        addAction("Safe phone actions") { showSafeActions() }
        addAction("Audit history") { showHistory() }
        root.addView(buttons)

        content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(content)
        root.addView(JarvisUiStyle.styleButton(this, Button(this).apply {
            text = "Back"
            setOnClickListener { finish() }
        }), JarvisUiStyle.buttonParams(this))
        setContentView(JarvisUiStyle.scrollView(this, root))
    }

    /**
     * Runs the existing Operations Manager and specialist workflow off the UI thread.
     * Task state and reports are persisted by JarvisAgentTeamManager; this screen
     * only reports the result returned by that workflow and never invents completion.
     */
    private fun runAdvancedTask(rawGoal: String) {
        val goal = rawGoal.trim().take(500)
        if (goal.isBlank()) {
            AlertDialog.Builder(this).setMessage("Describe the task you want JARVIS to complete first.")
                .setPositiveButton("OK", null).show()
            return
        }
        if (plannerRunning) return
        plannerRunning = true
        content.removeAllViews()
        content.addView(TextView(this).apply {
            text = "JARVIS Operations Manager is assigning this task to specialist teams and running the supported steps…"
            textSize = 15f
            setPadding(0, 16, 0, 16)
        })
        plannerExecutor.execute {
            val result = runCatching {
                JarvisAgentTeamManager.createTask(this, goal, JarvisSettingsStore.read(this))
            }
            runOnUiThread {
                plannerRunning = false
                if (isFinishing || isDestroyed) return@runOnUiThread
                content.removeAllViews()
                val report = result.getOrElse { error ->
                    "Task could not be started: ${error.message ?: error.javaClass.simpleName}"
                }
                content.addView(TextView(this).apply {
                    text = report
                    textSize = 15f
                    setPadding(0, 16, 0, 16)
                })
                content.addView(TextView(this).apply {
                    text = JarvisAgentTeamManager.statusReport(this@ChatWorkAgentActivity)
                    textSize = 13f
                    setPadding(0, 8, 0, 8)
                })
                content.addView(Button(this).apply {
                    text = "Refresh task progress"
                    isAllCaps = false
                    setOnClickListener {
                        content.removeAllViews()
                        content.addView(TextView(this@ChatWorkAgentActivity).apply {
                            text = JarvisAgentTeamManager.statusReport(this@ChatWorkAgentActivity)
                            textSize = 15f
                            setPadding(0, 16, 0, 16)
                        })
                    }
                })
            }
        }
    }

    private fun createPlan(rawGoal: String) {
        val goal = rawGoal.trim().take(500)
        if (goal.isBlank()) {
            AlertDialog.Builder(this).setMessage("Enter a task first.")
                .setPositiveButton("OK", null).show()
            return
        }
        if (plannerRunning) return
        val localModelId = JarvisSettingsStore.selectedLocalQwenModel(this)
        val localModel = QwenModelManager(this).models.firstOrNull { it.id == localModelId }
        val plannerLabel = localModel?.title ?: "JARVIS AI API fallback order"
        val capabilitySnapshot = JarvisMobileCapabilitySnapshot.read(this)
        plannerRunning = true
        pendingGoal = ""
        pendingSteps = emptyList()
        content.removeAllViews()
        content.addView(TextView(this).apply {
            text = "Preparing a task plan with ${plannerLabel}… Keep ChatWork open."
            textSize = 15f
            setPadding(0, 16, 0, 16)
        })

        plannerExecutor.execute {
            val result = runCatching {
                val prompt = """
                    Create a practical, safe task plan for this goal:
                    $goal

                    Current Android device capabilities and permission state:
                    $capabilitySnapshot
                    Only plan actions supported by these capabilities. If a required permission or service is unavailable, explain that setup is needed instead of assuming access.

                    Reply in the same language and writing style as the goal.
                    Give 3 to 6 short numbered steps only.
                    Each step must be an explanation or a reversible, user-confirmed action.
                    Do not claim to have performed anything.
                    Do not request passwords, OTPs, payment details, or private credentials.
                    Do not include shell commands, code execution, or destructive actions.
                    If the goal needs an unsupported capability, clearly mark that step as requiring a supported app or human action.
                """.trimIndent()
                JarvisSettingsStore.generateReply(this, prompt, JarvisSettingsStore.read(this))
            }
            runOnUiThread {
                plannerRunning = false
                if (isFinishing || isDestroyed) return@runOnUiThread
                val generated = result.getOrNull()
                if (generated == null) {
                    content.removeAllViews()
                    content.addView(TextView(this).apply {
                        text = "Could not generate the plan: ${result.exceptionOrNull()?.message ?: "offline inference failed"}"
                        textSize = 15f
                    })
                    return@runOnUiThread
                }
                val steps = generated.lines()
                    .map { it.trim().replace(Regex("^[\\s]*([0-9]+[.)]|[-*•])\\s*"), "").trim() }
                    .filter { it.isNotBlank() }
                    .take(6)
                    .ifEmpty { listOf(generated.trim().take(1200)) }
                pendingGoal = goal
                pendingSteps = steps
                content.removeAllViews()
                content.addView(TextView(this).apply {
                    text = "AI-generated plan for:\n" + goal + "\n\n" +
                        steps.mapIndexed { index, step -> (index + 1).toString() + ". " + step }.joinToString("\n")
                    textSize = 16f
                    setPadding(0, 16, 0, 16)
                })
                content.addView(TextView(this).apply {
                    text = "Generated using ${plannerLabel}. Review every step. Approval saves the plan only; no actions run automatically."
                    textSize = 13f
                })
                content.addView(Button(this).apply {
                    text = "Approve plan"
                    isAllCaps = false
                    setOnClickListener { approvePlan() }
                })
                content.addView(Button(this).apply {
                    text = "Discard plan"
                    isAllCaps = false
                    setOnClickListener {
                        pendingGoal = ""
                        pendingSteps = emptyList()
                        content.removeAllViews()
                    }
                })
            }
        }
    }

    private fun approvePlan() {
        if (pendingGoal.isBlank() || pendingSteps.isEmpty()) return
        appendAudit("APPROVED_PLAN_ONLY", pendingGoal, "Plan saved; no action executed.")
        pendingGoal = ""
        pendingSteps = emptyList()
        content.removeAllViews()
        content.addView(TextView(this).apply {
            text = "Plan approved and saved to local audit history. No actions were executed."
            textSize = 16f
        })
    }

    private fun showSemanticDiagnostics() {
        AlertDialog.Builder(this)
            .setTitle("JARVIS · E5 Semantic Memory")
            .setMessage(JarvisSemanticDiagnostics.report(this))
            .setPositiveButton("Refresh") { _, _ -> showSemanticDiagnostics() }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun showCapabilityReport() {
        val report = JarvisMobileCapabilitySnapshot.read(this) + "\n\n" + JarvisDeviceContext.snapshot(this) + "\n\n" + JarvisMobileCapabilitySnapshot.permissionHelp(this)
        AlertDialog.Builder(this).setTitle("JARVIS · Phone readiness")
            .setMessage(report)
            .setPositiveButton("OK", null)
            .show()
    }

    private data class SafeAction(val label: String, val details: String, val intent: Intent)

    private fun showSafeActions() {
        val actions = listOf(
            SafeAction("Open Wi-Fi settings", "Opens Android Wi-Fi settings. ChatWork will not toggle Wi-Fi.", Intent(android.provider.Settings.ACTION_WIFI_SETTINGS)),
            SafeAction("Open Bluetooth settings", "Opens Android Bluetooth settings. ChatWork will not toggle Bluetooth.", Intent(android.provider.Settings.ACTION_BLUETOOTH_SETTINGS)),
            SafeAction("Open Display settings", "Opens Android Display settings. No setting is changed automatically.", Intent(android.provider.Settings.ACTION_DISPLAY_SETTINGS)),
            SafeAction("Open this app's notification settings", "Opens notification settings for ChatWork.", Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, packageName)),
            SafeAction("Create a phone reminder", "Opens ChatWork reminder editor. You choose the reminder title, date, time and repeat mode, then confirm scheduling.", Intent(this, AssistantToolsActivity::class.java).putExtra("open_reminder_editor", true)),
            SafeAction("Create a calendar event", "Opens the event form. You review the title and time, then save in your phone calendar app.", Intent(this, AssistantToolsActivity::class.java).putExtra("open_calendar_editor", true))
        ).filter { it.intent.resolveActivity(packageManager) != null }
        val labels = actions.map { it.label }.toMutableList()
        labels.add("Launch an installed app…")
        AlertDialog.Builder(this).setTitle("Choose a safe phone action")
            .setItems(labels.toTypedArray()) { _, index ->
                if (index == actions.size) chooseInstalledApp()
                else confirmAndRun(actions[index])
            }.setNegativeButton("Cancel", null).show()
    }

    private fun chooseInstalledApp() {
        val pm = packageManager
        val apps = pm.queryIntentActivities(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0
        ).filter { it.activityInfo.packageName != packageName }
            .sortedBy { it.loadLabel(pm).toString().lowercase() }
        if (apps.isEmpty()) {
            Toast.makeText(this, "No launchable apps found.", Toast.LENGTH_SHORT).show()
            return
        }
        AlertDialog.Builder(this).setTitle("Choose app to launch")
            .setItems(apps.map { it.loadLabel(pm).toString() }.toTypedArray()) { _, index ->
                val info = apps[index].activityInfo
                val launch = pm.getLaunchIntentForPackage(info.packageName)
                if (launch != null) confirmAndRun(
                    SafeAction("Launch " + info.loadLabel(pm), "Opens the selected app. ChatWork does not read its screen or enter data.", launch)
                )
            }.setNegativeButton("Cancel", null).show()
    }

    private fun confirmAndRun(action: SafeAction) {
        AlertDialog.Builder(this).setTitle("Review action")
            .setMessage(action.label + "\n\n" + action.details + "\n\nRun this action now?")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Run") { _, _ ->
                try {
                    startActivity(action.intent)
                    appendAudit("ACTION_LAUNCH_REQUESTED", action.label, "Android accepted the launch request; destination completion is not verified.")
                } catch (failure: Exception) {
                    appendAudit("ACTION_FAILED", action.label, failure.javaClass.simpleName)
                    Toast.makeText(this, "Could not open: " + action.label, Toast.LENGTH_LONG).show()
                }
            }.show()
    }

    override fun onDestroy() {
        plannerExecutor.shutdownNow()
        super.onDestroy()
    }

    private fun appendAudit(type: String, title: String, details: String) {
        val record = listOf(
            UUID.randomUUID().toString(),
            System.currentTimeMillis().toString(),
            type,
            title.replace("\n", " ").replace("\t", " "),
            details.replace("\n", " ").replace("\t", " ")
        ).joinToString("\t")
        val old = prefs.getString("audit", "").orEmpty()
        val updated = (listOf(record) + old.lines().filter { it.isNotBlank() }).take(100)
        prefs.edit().putString("audit", updated.joinToString("\n")).apply()
    }

    private fun showHistory() {
        val records = prefs.getString("audit", "").orEmpty().lines().filter { it.isNotBlank() }
        if (records.isEmpty()) {
            AlertDialog.Builder(this).setTitle("Agent audit history")
                .setMessage("No agent records yet.")
                .setPositiveButton("OK", null).show()
            return
        }
        val labels = records.map { line ->
            val parts = line.split('\t')
            val time = parts.getOrNull(1)?.toLongOrNull()?.let {
                DateFormat.getDateTimeInstance().format(Date(it))
            } ?: "Unknown time"
            time + " — " + parts.getOrNull(2).orEmpty() + ": " + parts.getOrNull(3).orEmpty()
        }
        AlertDialog.Builder(this).setTitle("Local agent audit history")
            .setItems(labels.toTypedArray()) { _, index ->
                val parts = records[index].split('\t')
                AlertDialog.Builder(this).setTitle(parts.getOrNull(2).orEmpty())
                    .setMessage("Action: " + parts.getOrNull(3).orEmpty() +
                        "\n\nDetails: " + parts.getOrNull(4).orEmpty())
                    .setPositiveButton("OK", null).show()
            }
            .setNeutralButton("Clear history") { _, _ ->
                AlertDialog.Builder(this).setMessage("Delete all local agent audit records?")
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Delete") { _, _ -> prefs.edit().remove("audit").apply() }
                    .show()
            }
            .setNegativeButton("Close", null).show()
    }
}

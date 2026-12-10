package com.worklyindia.aivoice

import android.app.Activity
import android.app.AlarmManager
import android.app.AlertDialog
import android.app.PendingIntent
import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Build
import java.util.Locale
import android.widget.Button
import android.widget.DatePicker
import android.widget.TimePicker
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Spinner
import android.widget.ArrayAdapter
import android.widget.Toast
import java.io.BufferedReader
import java.io.InputStreamReader
import java.util.Calendar
import java.security.MessageDigest
import org.json.JSONObject

/** User-controlled local memory, selected text-file context, reminders and app shortcuts. */
class AssistantToolsActivity : Activity() {
    private val prefs by lazy { getSharedPreferences("chatwork_user_memory", MODE_PRIVATE) }
    private val toolsPrefs by lazy { getSharedPreferences("chatwork_assistant_tools", MODE_PRIVATE) }
    private lateinit var root: LinearLayout
    private lateinit var assistantToggleButton: Button
    private lateinit var aiConnectionStatus: TextView
    private var runtimeProfiler: JarvisRuntimeProfiler? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(JarvisUiStyle.dp(this@AssistantToolsActivity, 20), JarvisUiStyle.dp(this@AssistantToolsActivity, 20), JarvisUiStyle.dp(this@AssistantToolsActivity, 20), JarvisUiStyle.dp(this@AssistantToolsActivity, 24))
        }
        val requestedPage = when {
            intent.getBooleanExtra("open_add_memory", false) ||
                intent.getBooleanExtra("open_review_memory", false) -> "memory"
            intent.getBooleanExtra("open_role_rules", false) ||
                intent.getBooleanExtra("open_import_documents", false) ||
                intent.getBooleanExtra("open_manage_documents", false) -> "roles"
            else -> intent.getStringExtra("jarvis_page").orEmpty()
        }
        val hasInternalWorkflow = intent.extras?.keySet()?.any { it.startsWith("open_") } == true
        if (requestedPage.isBlank() && !hasInternalWorkflow) {
            // The former Assistant Tools hub is retired. Keep this legacy Activity
            // as an internal workflow host, but route direct launches to Permissions.
            startActivity(Intent(this, JarvisPermissionSetupActivity::class.java))
            finish()
            return
        }
        if (requestedPage.isNotBlank()) {
            renderDedicatedPage(requestedPage)
            setContentView(JarvisUiStyle.scrollView(this, root))
            when {
                intent.getBooleanExtra("open_add_memory", false) -> addMemory()
                intent.getBooleanExtra("open_review_memory", false) -> reviewMemory()
                intent.getBooleanExtra("open_role_rules", false) -> manageRoleRules()
                intent.getBooleanExtra("open_import_documents", false) -> chooseFile()
                intent.getBooleanExtra("open_manage_documents", false) -> manageImportedDocuments()
            }
            return
        }
        root.addView(TextView(this).apply {
            text = "JARVIS Assistant Tools"
            textSize = 24f
        })
        root.addView(TextView(this).apply {
            text = "AI-connected mobile assistant. Voice commands can control supported phone actions after you enable Mobile Control."
            setPadding(0, 12, 0, 12)
        })
        addButton("JARVIS Control Center · All 12 Systems") { startActivity(Intent(this, JarvisControlCenterActivity::class.java)) }
        assistantToggleButton = addButton(assistantToggleLabel()) { toggleAssistant() }
        aiConnectionStatus = TextView(this).apply {
            text = aiConnectionLabel()
            setPadding(0, 8, 0, 8)
        }
        root.addView(aiConnectionStatus)
        addButton("AI Settings / Model Downloads") { startActivity(Intent(this, SpeechDownloadsActivity::class.java)) }
        addButton("Prism Download Manager · Downloads / Site Grabber") { startActivity(Intent(this, JarvisPrismDownloadActivity::class.java)) }
        addButton("JARVIS Runtime RAM / Thermal Profile") { showRuntimeProfile() }
        addButton("Run 5-minute RAM / thermal / battery soak profile") { startRuntimeSoakProfile() }
        addButton("Test AI Connection") { testAiConnection() }
        addButton("Add memory") { addMemory() }
        addButton("Search semantic memories") { searchSemanticMemories() }
        addButton("Personal memories in AI prompts: ${if (prefs.getBoolean("allow_ai_context", false)) "ON" else "OFF"}") { configureMemoryAiSharing() }
        addButton("Review / edit / delete / clear memory") { reviewMemory() }
        addButton("JARVIS Personal Learning · Preferences & activity") { personalLearningSettings() }
        addButton("JARVIS Self-Improvement · Action feedback") { selfImprovementSettings() }
        addButton("JARVIS AI Roles & User Rules · Add / Edit / Delete") { manageRoleRules() }
        addButton("Import multiple text files / PDFs (up to 5)") { chooseFile() }
        addButton("Manage imported documents") { manageImportedDocuments() }
        addButton("Download Model · Semantic Memory") { startActivity(Intent(this, JarvisDownloadModelActivity::class.java)) }
        addButton("JARVIS Notification Intelligence") { startActivity(Intent(this, JarvisNotificationsActivity::class.java)) }
        addButton("JARVIS Call Manager · Open dialer") { openCallManager() }
        addButton("Choose contact to call") { chooseContactToCall() }
        addButton("JARVIS Agent Team Manager") { startActivity(Intent(this, JarvisAgentTeamActivity::class.java)) }
        addButton("AI Agent - Plan & Approval History") { startActivity(Intent(this, ChatWorkAgentActivity::class.java)) }
        addButton("Schedule phone reminder") { scheduleReminder() }
        addButton("Manage / cancel reminders") { manageReminders() }
        addButton("Add event to phone calendar") { addCalendarEvent() }
        addButton("JARVIS MCP Connections · Servers & Tools") { startActivity(Intent(this, JarvisMcpSettingsActivity::class.java)) }
        addButton("JARVIS Smart Home · Home Assistant") { startActivity(Intent(this, JarvisHomeAssistantSettingsActivity::class.java)) }
        addButton("JARVIS Background Tasks · Status & Controls") { showBackgroundTaskControls() }
        addButton("JARVIS Mobile Control") { startActivity(Intent(this, MobileControlActivity::class.java)) }
        addButton("Open an installed app") { showApps() }
        addButton("Back") { finish() }
        setContentView(JarvisUiStyle.scrollView(this, root))
        // Explicit entry points let the JARVIS agent open every Assistant Tools
        // workflow directly, then inspect the real dialog/screen before proceeding.
        when {
            intent.getBooleanExtra("open_test_ai_connection", false) -> testAiConnection()
            intent.getBooleanExtra("open_add_memory", false) -> addMemory()
            intent.getBooleanExtra("open_review_memory", false) -> reviewMemory()
            intent.getBooleanExtra("open_role_rules", false) -> manageRoleRules()
            intent.getBooleanExtra("open_import_documents", false) -> chooseFile()
            intent.getBooleanExtra("open_manage_documents", false) -> manageImportedDocuments()
            intent.getBooleanExtra("open_call_manager", false) -> openCallManager()
            intent.getBooleanExtra("open_choose_contact", false) -> chooseContactToCall()
            intent.getBooleanExtra("open_reminder_editor", false) -> scheduleReminder()
            intent.getBooleanExtra("open_manage_reminders", false) -> manageReminders()
            intent.getBooleanExtra("open_calendar_editor", false) -> addCalendarEvent()
            intent.getBooleanExtra("open_installed_apps", false) -> showApps()
            intent.getBooleanExtra("open_permission_setup", false) ->
                startActivity(Intent(this, JarvisPermissionSetupActivity::class.java))
        }
    }


    private fun renderDedicatedPage(page: String) {
        val title = when (page) {
            "memory" -> "JARVIS Memory"
            "roles" -> "JARVIS AI Roles & User Rules"
            else -> "JARVIS"
        }
        root.addView(TextView(this).apply {
            text = "‹   $title"
            textSize = 23f
            setOnClickListener { finish() }
        })
        root.addView(TextView(this).apply {
            text = when (page) {
                "memory" -> "Your personal memories stay on this phone. Review and manage what JARVIS can remember."
                "roles" -> "Configure JARVIS persona, your user role, behavior rules and local reference documents."
                else -> ""
            }
            setPadding(0, 10, 0, 16)
        })
        when (page) {
            "memory" -> {
                addButton("Add Memory") { addMemory() }
                addButton("Search Semantic Memories") { searchSemanticMemories() }
                addButton("Review / Edit / Delete / Clear Memory") { reviewMemory() }
                addButton("Semantic Memory Model") { startActivity(Intent(this, JarvisDownloadModelActivity::class.java)) }
            }
            "roles" -> {
                addButton("Add / Edit JARVIS AI Role") { editRole("JARVIS AI Role", JarvisRoleRules.aiRole(this), true) }
                addButton("Add / Edit My User Role") { editRole("My User Role", JarvisRoleRules.userRole(this), false) }
                addButton("Add / Edit / Delete Rules") { manageRoleRules() }
                addButton("Import multiple text files / PDFs (up to 5)") { chooseFile() }
                addButton("Review / Delete imported documents") { manageImportedDocuments() }
            }
            else -> finish()
        }
        addButton("Back") { finish() }
    }

    override fun onResume() {
        super.onResume()
        if (::assistantToggleButton.isInitialized) refreshAssistantToggle()
    }


    private fun showBackgroundTaskControls() {
        val task = JarvisAgentTaskManager.current(this)
        val summary = if (task == null) "No saved JARVIS task."
            else "Task: ${task.request}\nState: ${task.state}\nProgress: ${task.completedSteps}/${task.totalSteps}\nLast update: ${java.text.DateFormat.getDateTimeInstance().format(java.util.Date(task.updatedAt))}\nError: ${task.lastError.ifBlank { "None" }}"
        val options = arrayOf("Pause task", "Resume safely", "Stop task", "Enable background monitor", "Disable background monitor")
        AlertDialog.Builder(this)
            .setTitle("JARVIS Background Supervisor")
            .setMessage(summary)
            .setItems(options) { _, which ->
                try {
                    when (which) {
                        0 -> {
                            JarvisAgentTaskManager.pause(this, "Paused by user from Assistant Tools")
                            stopService(Intent(this, JarvisTaskForegroundService::class.java))
                        }
                        1 -> resumeBackgroundTask()
                        2 -> {
                            JarvisAgentTaskManager.cancel(this)
                            stopService(Intent(this, JarvisTaskForegroundService::class.java))
                        }
                        3 -> JarvisBackgroundSupervisor.schedule(this)
                        4 -> JarvisBackgroundSupervisor.stop(this)
                    }
                    if (which != 1) {
                        Toast.makeText(this, "Background task setting updated.", Toast.LENGTH_LONG).show()
                    }
                } catch (error: Exception) {
                    Toast.makeText(this, error.message ?: "Could not update task.", Toast.LENGTH_LONG).show()
                }
            }
            .setNegativeButton("Close", null)
            .show()
    }

    /**
     * Resume is an execution action, not just a journal-state change. Re-check
     * that JARVIS is enabled, reset only interrupted checkpoints, keep the
     * foreground notification visible, and let the normal screen-aware planner
     * reconcile the next step before performing any phone action.
     */
    private fun resumeBackgroundTask() {
        val current = JarvisAgentTaskManager.current(this)
            ?: error("There is no saved task to resume.")
        check(current.state == JarvisAgentTaskManager.State.PAUSED) {
            "Only a paused JARVIS task can be resumed."
        }
        val config = JarvisSettingsStore.read(this)
        check(config.active) { "Enable JARVIS in Assistant Tools before resuming a task." }

        JarvisAgentTaskManager.prepareForResume(this)
        JarvisTaskForegroundService.start(this)
        Toast.makeText(this, "Task resumed. JARVIS is re-checking the current screen…", Toast.LENGTH_LONG).show()
        Thread({
            val result = runCatching {
                MobileActionEngine.execute(applicationContext, "continue task", config)
            }
            runOnUiThread {
                val message = result.getOrElse {
                    "Could not resume task: ${it.message ?: it.javaClass.simpleName}"
                } ?: "JARVIS task processing stopped without a completion result."
                Toast.makeText(this, message.take(220), Toast.LENGTH_LONG).show()
            }
        }, "JARVIS-background-resume").start()
    }

    private fun startRuntimeSoakProfile() {
        val active = runtimeProfiler
        if (active?.isRunning() == true) {
            AlertDialog.Builder(this)
                .setTitle("Stop JARVIS runtime profile?")
                .setMessage("The current measurements will be saved as a CSV file.")
                .setNegativeButton("Continue", null)
                .setPositiveButton("Stop and save") { _, _ -> active.stop() }
                .show()
            return
        }
        AlertDialog.Builder(this)
            .setTitle("5-minute device soak profile")
            .setMessage(
                "This records real available RAM, app PSS, Java heap, thermal status and battery level/temperature every 5 seconds. Start the JARVIS features you want to measure while it runs. It does not generate synthetic load or claim a benchmark score."
            )
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Start") { _, _ ->
                val profiler = JarvisRuntimeProfiler(applicationContext)
                runtimeProfiler = profiler
                val started = profiler.start(durationMs = 300_000L, intervalMs = 5_000L) { report ->
                    val thermal = when {
                        report.maxThermalStatus >= android.os.PowerManager.THERMAL_STATUS_SEVERE -> "Severe"
                        report.maxThermalStatus >= android.os.PowerManager.THERMAL_STATUS_MODERATE -> "Moderate"
                        else -> "Normal / light"
                    }
                    AlertDialog.Builder(this)
                        .setTitle("JARVIS profile saved")
                        .setMessage(
                            "Samples: ${report.samples}\nDuration: ${report.durationMs / 1000}s\n" +
                                "Minimum available RAM: ${report.minAvailableRamMb} MB\n" +
                                "Maximum app PSS: ${report.maxPssMb} MB\n" +
                                "Maximum Java heap: ${report.maxHeapMb} MB\n" +
                                "Highest thermal status: $thermal\n" +
                                "Minimum battery: ${report.minBatteryPercent}%\n\nCSV: ${report.file.absolutePath}"
                        )
                        .setPositiveButton("OK", null)
                        .show()
                    runtimeProfiler = null
                }
                if (!started) {
                    runtimeProfiler = null
                    Toast.makeText(this, "Could not start runtime profiler.", Toast.LENGTH_LONG).show()
                } else {
                    Toast.makeText(this, "Profiling for 5 minutes. Exercise JARVIS during the capture.", Toast.LENGTH_LONG).show()
                }
            }
            .show()
    }

    private fun showRuntimeProfile() {
        val result = runCatching { JarvisRuntimeArbiter.profile(this) }
        val profile = result.getOrNull()
        if (profile == null) {
            AlertDialog.Builder(this)
                .setTitle("JARVIS Runtime Profile")
                .setMessage(result.exceptionOrNull()?.message ?: "Android memory information is unavailable.")
                .setPositiveButton("OK", null).show()
            return
        }
        val thermal = when {
            profile.thermalStatus >= android.os.PowerManager.THERMAL_STATUS_SEVERE -> "Severe"
            profile.thermalStatus >= android.os.PowerManager.THERMAL_STATUS_MODERATE -> "Moderate"
            else -> "Normal / light"
        }
        val embeddingFailure = JarvisRuntimeArbiter.embeddingBudgetFailure(this)
        val llmFailure = JarvisRuntimeArbiter.localLlmBudgetFailure(this)
        val message = "Physical RAM: ${profile.totalRamMb} MB\n" +
            "Available RAM: ${profile.availableRamMb} MB\n" +
            "Android low-memory flag: ${profile.lowMemory}\n" +
            "Thermal status: $thermal\n" +
            "E5 session active: ${profile.embeddingSessionActive}\n" +
            "ASR / Indic TTS model active: ${profile.speechModelActive}\n" +
            "Gujarati / Hindi / Latin OCR active: ${profile.ocrActive}\n" +
            "Local LLM active/reserved: ${profile.localLlmActive}\n\n" +
            "E5 admission: ${embeddingFailure ?: "Allowed by current RAM/thermal snapshot"}\n" +
            "Local LLM admission: ${llmFailure ?: "Allowed by current RAM/thermal snapshot"}\n\n" +
            "This is a live resource snapshot, not a sustained device benchmark."
        AlertDialog.Builder(this).setTitle("JARVIS Runtime Profile").setMessage(message)
            .setPositiveButton("Refresh") { _, _ -> showRuntimeProfile() }
            .setNegativeButton("Close", null).show()
    }

    private fun aiConnectionLabel(): String {
        val config = JarvisSettingsStore.read(this)
        return if (config.apiKey.isBlank()) "AI Connection: API key not saved"
        else "AI Connection: API key saved · ${config.provider.uppercase(Locale.ROOT)} (tap Test AI Connection)"
    }

    private fun testAiConnection() {
        val config = JarvisSettingsStore.read(this)
        if (config.apiKey.isBlank()) {
            Toast.makeText(this, "Save your AI provider API key in AI Settings first.", Toast.LENGTH_LONG).show()
            startActivity(Intent(this, JarvisSetupActivity::class.java))
            return
        }
        aiConnectionStatus.text = "AI Connection: Testing…"
        Thread {
            val result = runCatching {
                JarvisSettingsStore.generateReply(this, "Reply with exactly: JARVIS connected", config)
            }
            runOnUiThread {
                if (result.isSuccess) {
                    aiConnectionStatus.text = "AI Connection: Connected · ${config.provider.uppercase(Locale.ROOT)}"
                    Toast.makeText(this, "JARVIS AI connected successfully.", Toast.LENGTH_LONG).show()
                } else {
                    aiConnectionStatus.text = "AI Connection: Failed · Check provider and API key"
                    Toast.makeText(this, result.exceptionOrNull()?.message ?: "AI connection failed.", Toast.LENGTH_LONG).show()
                }
            }
        }.start()
    }



    private fun chooseContactToCall() {
        val intent = Intent(Intent.ACTION_PICK, android.provider.ContactsContract.CommonDataKinds.Phone.CONTENT_URI)
        runCatching { startActivityForResult(intent, 7202) }
            .onFailure { Toast.makeText(this, "No compatible contacts app is available.", Toast.LENGTH_LONG).show() }
    }

    private fun openCallManager() {
        val number = EditText(this).apply {
            hint = "Phone number (include country code if needed)"
            inputType = android.text.InputType.TYPE_CLASS_PHONE
        }
        AlertDialog.Builder(this).setTitle("JARVIS Call Manager")
            .setMessage("JARVIS opens the phone dialer with this number. Review it and tap Call yourself.")
            .setView(number).setNegativeButton("Cancel", null)
            .setPositiveButton("Open Dialer") { _, _ ->
                val value = number.text.toString().trim()
                if (value.isBlank()) Toast.makeText(this, "Enter a phone number first.", Toast.LENGTH_SHORT).show()
                else runCatching {
                    startActivity(Intent(Intent.ACTION_DIAL, android.net.Uri.parse("tel:" + android.net.Uri.encode(value))))
                }.onFailure { Toast.makeText(this, "Could not open the phone dialer.", Toast.LENGTH_LONG).show() }
            }.show()
    }

    private fun assistantToggleLabel(): String {
        val active = WakeWordAssistantService.isRunning ||
            getSharedPreferences(WakeWordAssistantService.PREFS, MODE_PRIVATE)
                .getBoolean(WakeWordAssistantService.KEY_ACTIVE, false)
        return if (active) "AI Active · ON — Tap to turn OFF"
        else "AI Active · OFF — Tap to enable"
    }

    private fun refreshAssistantToggle() {
        assistantToggleButton.text = assistantToggleLabel()
    }

    private fun toggleAssistant() {
        val prefs = getSharedPreferences(WakeWordAssistantService.PREFS, MODE_PRIVATE)
        if (WakeWordAssistantService.isRunning || prefs.getBoolean(WakeWordAssistantService.KEY_ACTIVE, false)) {
            prefs.edit().putBoolean(WakeWordAssistantService.KEY_ACTIVE, false).apply()
            JarvisSettingsStore.setActive(this, false)
            val stop = Intent(this, WakeWordAssistantService::class.java).setAction(WakeWordAssistantService.ACTION_STOP)
            runCatching { startService(stop) }.onFailure {
                stopService(Intent(this, WakeWordAssistantService::class.java))
            }
            Toast.makeText(this, "JARVIS stopping…", Toast.LENGTH_SHORT).show()
            assistantToggleButton.text = "AI Active · OFF — Tap to enable"
            return
        }
        // The existing setup flow checks language, downloaded/tested models and microphone permissions.
        chooseAssistantLanguage()
    }

    private fun chooseAssistantLanguage() {
        val labels = arrayOf("Hindi", "Gujarati", "English (India)")
        val codes = arrayOf("hi", "gu", "en")
        val prefs = getSharedPreferences(WakeWordAssistantService.PREFS, MODE_PRIVATE)
        var selected = codes.indexOf(prefs.getString(WakeWordAssistantService.KEY_LANGUAGE, "hi")).coerceAtLeast(0)
        AlertDialog.Builder(this).setTitle("Enable JARVIS")
            .setMessage("JARVIS uses the microphone for on-device wake-word detection and shows a persistent foreground notification. You can swipe ChatWork away from Recent Apps without pressing Stop listening. For reliable background operation on this phone, set ChatWork battery usage to Unrestricted and enable Auto-launch if your device provides that setting. Android or the phone manufacturer can still stop services under extreme power or thermal conditions.")
            .setNeutralButton("Battery settings") { _, _ ->
                runCatching { startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.parse("package:$packageName"))) }
            }
            .setSingleChoiceItems(labels, selected) { _, which -> selected = which }
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Continue") { _, _ -> checkAssistantReady(codes[selected]) }.show()
    }

    private fun checkAssistantReady(language: String) {
        val packs = SpeechPackDownloadManager(this)
        val missing = mutableListOf<String>()
        val wakePack = SpeechModelCatalog.chatWorkWakeWord()
        if (!WakeWordEngineFactory.isReady(this)) missing.add("JARVIS Wake Word · English")
        else if (!packs.isModelTested(wakePack)) missing.add("Test Model · JARVIS Wake Word")
        if (!OfflineSpeechEngineFactory.isReady(this, SpeechModelCatalog.indicConformer(language)))
            missing.add("IndicConformer ${language.uppercase(Locale.ROOT)} · Voice to Text")
        if (packs.snapshot(SpeechModelCatalog.indicTinyTts(language)).state != SpeechPackDownloadManager.State.COMPLETE)
            missing.add("Indic Tiny TTS ${language.uppercase(Locale.ROOT)} · Text to Voice")
        val qwen = QwenModelManager(this)
        if (qwen.models.none { qwen.snapshot(it).state == QwenModelManager.State.READY })
            missing.add("A downloaded and tested local AI model")
        if (missing.isNotEmpty()) {
            AlertDialog.Builder(this).setTitle("Models required")
                .setMessage("Download and test these first:\n\n" + missing.joinToString("\n"))
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Open Download Models") { _, _ ->
                    startActivity(Intent(this, SpeechDownloadsActivity::class.java))
                }.show()
            return
        }
        getSharedPreferences(WakeWordAssistantService.PREFS, MODE_PRIVATE).edit()
            .putString(WakeWordAssistantService.KEY_LANGUAGE, language).apply()
        val requested = mutableListOf<String>()
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED)
            requested.add(Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            requested.add(Manifest.permission.POST_NOTIFICATIONS)
        if (requested.isNotEmpty()) requestPermissions(requested.toTypedArray(), 6104)
        else startWakeAssistant()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != 6104) return
        if (grantResults.isNotEmpty() && grantResults.all { it == PackageManager.PERMISSION_GRANTED }) startWakeAssistant()
        else Toast.makeText(this, "Microphone and notification permissions are required to enable the assistant.", Toast.LENGTH_LONG).show()
    }

    private fun startWakeAssistant() {
        val pref = getSharedPreferences(WakeWordAssistantService.PREFS, MODE_PRIVATE)
        // Keep the two persisted activation stores in sync. The foreground service
        // checks JarvisSettingsStore.active when Android recreates a sticky service.
        // Without this write, the toggle can say ON while a recreated service exits.
        JarvisSettingsStore.setActive(this, true)
        pref.edit()
            .putBoolean(WakeWordAssistantService.KEY_ACTIVE, true)
            .putString(WakeWordAssistantService.KEY_ERROR, "")
            .apply()
        try {
            val intent = Intent(this, WakeWordAssistantService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(intent) else startService(intent)
            Toast.makeText(this, "Starting JARVIS…", Toast.LENGTH_SHORT).show()
            assistantToggleButton.text = "AI Active · STARTING…"
            assistantToggleButton.isEnabled = false
            assistantToggleButton.postDelayed({
                assistantToggleButton.isEnabled = true
                val active = WakeWordAssistantService.isRunning ||
                    pref.getBoolean(WakeWordAssistantService.KEY_ACTIVE, false)
                assistantToggleButton.text = if (active) {
                    "AI Active · ON — Tap to turn OFF"
                } else {
                    "AI Active · OFF — Tap to enable"
                }
                if (!active) {
                    val reason = pref.getString(WakeWordAssistantService.KEY_ERROR, "").orEmpty()
                    AlertDialog.Builder(this)
                        .setTitle("JARVIS could not start")
                        .setMessage(reason.ifBlank { "The microphone service stopped before listening started. Check model readiness and permissions, then try again." })
                        .setPositiveButton("OK", null)
                        .setNeutralButton("Open Model Downloads") { _, _ -> startActivity(Intent(this, SpeechDownloadsActivity::class.java)) }
                        .show()
                }
            }, 2500)
        } catch (e: Exception) {
            JarvisSettingsStore.setActive(this, false)
            pref.edit().putBoolean(WakeWordAssistantService.KEY_ACTIVE, false)
                .putString(WakeWordAssistantService.KEY_ERROR, e.message ?: "Could not start the foreground service.")
                .apply()
            Toast.makeText(this, "Could not start assistant: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    private fun addButton(label: String, action: () -> Unit): Button {
        val button = Button(this).apply {
            text = label
            isAllCaps = false
            setOnClickListener { action() }
        }
        JarvisUiStyle.styleButton(this, button)
        root.addView(button, JarvisUiStyle.buttonParams(this))
        val help = assistantToolHelp(label)
        if (help.isNotBlank()) root.addView(TextView(this).apply {
            text = help
            textSize = 14f
            setLineSpacing(JarvisUiStyle.dp(this@AssistantToolsActivity, 2).toFloat(), 1f)
            setPadding(JarvisUiStyle.dp(this@AssistantToolsActivity, 12), 0, JarvisUiStyle.dp(this@AssistantToolsActivity, 12), JarvisUiStyle.dp(this@AssistantToolsActivity, 12))
        })
        return button
    }

    /** Short, practical instructions shown directly below every Assistant Tools option. */
    private fun assistantToolHelp(label: String): String = when {
        label == "JARVIS Control Center · All 12 Systems" -> "Review the readiness of JARVIS memory, agents, visual intelligence, device connections, security, voice, and background systems. Status is based on locally available evidence."
        label == "JARVIS Runtime RAM / Thermal Profile" -> "View current physical RAM, available memory, thermal state, and whether heavyweight AI models are allowed to run."
        label == "Run 5-minute RAM / thermal / battery soak profile" -> "Measure real memory, app PSS, Java heap, thermal status, and battery every five seconds while you use JARVIS. The report is saved as a CSV file."
        label == "Search semantic memories" -> "Search saved memories by meaning when the semantic model is installed and device resources allow it. Keyword-based local memory remains available as a fallback."
        label.startsWith("Personal memories in AI prompts:") -> "Choose whether saved personal memories may be included in AI-provider prompts. This is a separate consent setting; local memory storage and retrieval continue when sharing is off."
        label == "Download Model · Semantic Memory" -> "Download the multilingual E5 model used for meaning-based memory and document retrieval. Downloads use mobile data only; Wi-Fi is never used."
        label.startsWith("JARVIS MCP Connections") -> "Pair trusted MCP servers, configure OAuth PKCE, inspect available tools, and explicitly allow-list the remote tools JARVIS may use."
        label.startsWith("JARVIS Smart Home") -> "Pair your own Home Assistant instance, discover available services, and approve each supported device action before it runs."
        label.startsWith("JARVIS Background Tasks") -> "Review the saved task journal, pause or stop work, and enable or disable the background supervisor. Paused side effects are not replayed blindly."
        label.startsWith("AI Active") -> "Turn JARVIS voice listening on or off. During setup, choose a language and complete the required voice model, microphone, and notification permissions."
        label == "AI Settings / Model Downloads" -> "Download, test, and manage speech-to-text, text-to-speech, wake-word, and offline local AI models such as Bharat-Tiny-LLM and Qwen3. Activate the assistant only after the required models show READY."
        label == "Test AI Connection" -> "Test connectivity for configured AI providers. A 401 error usually means the API key is invalid or expired. For quota or tool errors, review the provider and model settings."
        label == "Add memory" -> "Save a non-sensitive preference or short fact for JARVIS to remember. Do not save passwords, one-time codes, or private credentials."
        label == "Review / edit / delete / clear memory" -> "Review locally saved memories. Select an item to edit or delete it, or use Clear all to remove every local memory."
        label.startsWith("JARVIS Personal Learning") -> "Turn low-risk preference and coarse activity-pattern learning on or off. Review or clear learned data."
        label.startsWith("JARVIS Self-Improvement") -> "Review action feedback and add corrections. Describe the correct behavior when an action is wrong; JARVIS can use that correction in future actions."
        label.startsWith("JARVIS AI Roles") -> "Add, edit, or delete JARVIS roles, tone settings, and user-defined rules. Keep each rule clear and specific."
        label.startsWith("Import multiple") -> "Select up to five text files or PDFs. JARVIS can use their imported text as context for relevant questions and tasks."
        label == "Manage imported documents" -> "Review the list of imported files and use the available options to inspect or remove a document."
        label == "JARVIS Notification Intelligence" -> "Open JARVIS notification inspection and management tools. Enable Android notification access if the workflow requests it."
        label.startsWith("JARVIS Call Manager") -> "Open the phone dialer. Review the number and start the call yourself from the dialer."
        label == "Choose contact to call" -> "Choose a contact from the contact picker. JARVIS opens the dialer with that contact’s number."
        label == "JARVIS Agent Team Manager" -> "Manage available agents, their roles, and configuration. Choose the agent best suited to a task."
        label == "AI Agent - Plan & Approval History" -> "Review AI agent task plans, progress, and approval history. Check the status of pending or paused tasks."
        label == "Schedule phone reminder" -> "Set a reminder title, date, and time. Android alarm or notification permissions may be required."
        label == "Manage / cancel reminders" -> "Review scheduled reminders and cancel any reminder you no longer need."
        label == "Add event to phone calendar" -> "Enter a calendar event title, date, time, and details, then add it to your phone calendar."
        label == "JARVIS Mobile Control" -> "Configure Accessibility and use manual controls to tap or scroll visible phone controls. Enable the permission first; setup instructions are on the next page."
        label == "Open an installed app" -> "Choose an app from the list of installed launchable apps to open it."
        label == "Back" -> "Return to the previous screen."
        else -> ""
    }

    private fun addMemory() {
        val edit = EditText(this).apply { hint = "Memory (avoid sensitive information)" }
        AlertDialog.Builder(this).setTitle("Save local memory").setView(edit)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Continue") { _, _ ->
                val value = edit.text.toString().trim()
                if (value.isNotBlank()) {
                    AlertDialog.Builder(this)
                        .setTitle("Confirm memory storage")
                        .setMessage("Save this text on this device and, when the multilingual E5 model is installed and device RAM allows, index it for semantic search? Do not save passwords, OTPs, financial credentials, or other sensitive information.\n\n" + value.take(500))
                        .setNegativeButton("Cancel", null)
                        .setPositiveButton("I agree — save") { _, _ -> saveApprovedMemory(value) }
                        .show()
                }
            }.show()
    }

    private fun saveApprovedMemory(value: String) {
        val old = prefs.getString("items", "").orEmpty()
        val existing = old.split("\n").filter { it.isNotBlank() }
        if (value !in existing) {
            prefs.edit().putString("items", if (old.isBlank()) value else old + "\n" + value).apply()
        }
        if (!JarvisSemanticModelManager.isInstalled(this)) {
            Toast.makeText(this, "Saved locally. Install the E5 semantic model to enable vector search.", Toast.LENGTH_LONG).show()
            reviewMemory()
            return
        }
        Toast.makeText(this, "Saved locally. Building private semantic index…", Toast.LENGTH_SHORT).show()
        Thread({
            val id = runCatching {
                JarvisSemanticRuntime.rememberApprovedText(applicationContext, value, explicitConsent = true)
            }.getOrNull()
            if (id != null) rememberSemanticId(value, id)
            runOnUiThread {
                Toast.makeText(
                    this,
                    if (id != null) "Saved and indexed for semantic search."
                    else "Saved locally; semantic indexing is paused by the RAM/thermal budget or model availability.",
                    Toast.LENGTH_LONG
                ).show()
                reviewMemory()
            }
        }, "JARVIS-memory-index").start()
    }

    private fun configureMemoryAiSharing() {
        val enabled = prefs.getBoolean("allow_ai_context", false)
        AlertDialog.Builder(this)
            .setTitle("Personal memory privacy")
            .setMessage(
                if (enabled)
                    "Saved memories may be included in prompts sent to your configured AI provider. Turn this OFF to stop sharing them in future prompts."
                else
                    "When enabled, JARVIS may retrieve user-approved saved memories and include relevant excerpts in prompts sent to your configured AI provider. This can send those excerpts outside this device. Semantic retrieval remains local; sharing occurs only because you enable this setting."
            )
            .setNegativeButton("Cancel", null)
            .setPositiveButton(if (enabled) "Turn OFF" else "I agree — turn ON") { _, _ ->
                prefs.edit().putBoolean("allow_ai_context", !enabled).apply()
                recreate()
            }
            .show()
    }

    private fun memoryKey(value: String): String =
        MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    private fun rememberSemanticId(value: String, id: String) {
        val map = runCatching { JSONObject(prefs.getString("semantic_ids", "{}") ?: "{}") }
            .getOrDefault(JSONObject())
        map.put(memoryKey(value), id)
        prefs.edit().putString("semantic_ids", map.toString()).apply()
    }

    private fun deleteSemanticMemory(value: String) {
        val map = runCatching { JSONObject(prefs.getString("semantic_ids", "{}") ?: "{}") }
            .getOrDefault(JSONObject())
        val key = memoryKey(value)
        val id = map.optString(key).takeIf { it.isNotBlank() }
        if (id != null) runCatching { JarvisSemanticRuntime.forgetApprovedMemory(applicationContext, id) }
        map.remove(key)
        prefs.edit().putString("semantic_ids", map.toString()).apply()
    }

    private fun indexApprovedMemory(value: String) {
        if (!JarvisSemanticModelManager.isInstalled(this)) return
        Thread({
            val id = runCatching {
                JarvisSemanticRuntime.rememberApprovedText(applicationContext, value, explicitConsent = true)
            }.getOrNull()
            if (id != null) runCatching { rememberSemanticId(value, id) }
        }, "JARVIS-memory-reindex").start()
    }

    private fun searchSemanticMemories() {
        if (!JarvisSemanticModelManager.isInstalled(this)) {
            Toast.makeText(this, "Download the multilingual E5 model first.", Toast.LENGTH_LONG).show()
            return
        }
        val query = EditText(this).apply { hint = "Search saved memories by meaning" }
        AlertDialog.Builder(this).setTitle("Semantic memory search").setView(query)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Search") { _, _ ->
                val text = query.text.toString().trim()
                if (text.isBlank()) return@setPositiveButton
                Toast.makeText(this, "Searching on-device…", Toast.LENGTH_SHORT).show()
                Thread({
                    val hits = runCatching {
                        JarvisSemanticRuntime.searchApprovedMemories(applicationContext, text, 8)
                    }.getOrNull()
                    runOnUiThread {
                        val rows = hits.orEmpty()
                        val message = when {
                            hits == null -> "Semantic search is currently unavailable because of RAM, thermal pressure, or model state. Your local memories remain saved."
                            rows.isEmpty() -> "No semantically matching indexed memories were found."
                            else -> rows.joinToString("\n\n") { "• ${it.text.take(500)} (similarity ${"%.2f".format(it.score)})" }
                        }
                        AlertDialog.Builder(this).setTitle("Semantic search results")
                            .setMessage(message).setPositiveButton("Done", null).show()
                    }
                }, "JARVIS-memory-search").start()
            }.show()
    }

    private fun reviewMemory() {
        val items = prefs.getString("items", "").orEmpty().split("\n").filter { it.isNotBlank() }
        val dialog = AlertDialog.Builder(this).setTitle("Saved memories")
        if (items.isEmpty()) {
            dialog.setMessage("No saved memories.").setPositiveButton("OK", null).show()
            return
        }
        dialog.setItems(items.toTypedArray()) { _, index -> memoryActions(items, index) }
            .setNeutralButton("Clear all") { _, _ ->
                AlertDialog.Builder(this).setMessage("Delete all saved memory?")
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Clear") { _, _ ->
                        prefs.edit().remove("items").remove("semantic_ids").apply()
                        runCatching {
                            JarvisSemanticMemory(applicationContext, namespace = "saved_memories").retainIds(emptySet())
                        }
                    }
                    .show()
            }
            .setPositiveButton("Done", null).show()
    }

    private fun memoryActions(items: List<String>, index: Int) {
        AlertDialog.Builder(this).setMessage(items[index]).setTitle("Memory")
            .setNeutralButton("Edit") { _, _ ->
                val input = EditText(this).apply { setText(items[index]) }
                AlertDialog.Builder(this).setTitle("Edit memory").setView(input)
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Save") { _, _ ->
                        val newValue = input.text.toString().trim()
                        val revised = items.toMutableList()
                        if (newValue.isBlank()) {
                            deleteSemanticMemory(items[index])
                            revised.removeAt(index)
                            prefs.edit().putString("items", revised.joinToString("\n")).apply()
                        } else {
                            deleteSemanticMemory(items[index])
                            revised[index] = newValue
                            prefs.edit().putString("items", revised.joinToString("\n")).apply()
                            if (newValue != items[index]) indexApprovedMemory(newValue)
                        }
                        reviewMemory()
                    }.show()
            }
            .setNegativeButton("Delete") { _, _ ->
                deleteSemanticMemory(items[index])
                prefs.edit().putString(
                    "items", items.filterIndexed { i, _ -> i != index }.joinToString("\n")
                ).apply()
                reviewMemory()
            }
            .setPositiveButton("Close", null).show()
    }

    private fun personalLearningSettings() {
        val enabled = JarvisPersonalLearning.isEnabled(this)
        val learned = JarvisPersonalLearning.context(this).ifBlank { "No preferences or activity pattern learned yet." }
        AlertDialog.Builder(this)
            .setTitle("JARVIS Personal Learning")
            .setMessage(
                "Learning: ${if (enabled) "ON" else "OFF"}\n\n" +
                "JARVIS learns only coarse time-of-day usage and explicit low-risk reply preferences. " +
                "It does not save raw conversations, audio, contacts, message contents, location or passwords.\n\n" +
                "Learned context:\n$learned"
            )
            .setPositiveButton(if (enabled) "Turn off" else "Turn on") { _, _ ->
                JarvisPersonalLearning.setEnabled(this, !enabled)
                Toast.makeText(this, "Personal learning ${if (enabled) "paused" else "enabled"}.", Toast.LENGTH_SHORT).show()
            }
            .setNeutralButton("Clear learned data") { _, _ ->
                AlertDialog.Builder(this)
                    .setMessage("Clear learned preferences and coarse activity pattern for this account on this device?")
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Clear") { _, _ ->
                        JarvisPersonalLearning.clear(this)
                        Toast.makeText(this, "Learned data cleared.", Toast.LENGTH_SHORT).show()
                    }.show()
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun selfImprovementSettings() {
        val enabled = JarvisSelfImprovement.isEnabled(this)
        val learned = JarvisSelfImprovement.context(this).ifBlank {
            "No verified action outcomes or user-approved corrections recorded yet."
        }
        val options = arrayOf(
            if (enabled) "Turn verified outcome learning OFF" else "Turn verified outcome learning ON",
            "Add a correction JARVIS should learn",
            "Review / edit / delete learned corrections",
            "Clear all local learning"
        )
        AlertDialog.Builder(this)
            .setTitle("JARVIS Self-Improvement")
            .setMessage(
                "Verified outcome learning: ${if (enabled) "ON" else "OFF"} · Local device only\n\n" +
                "When enabled, JARVIS stores only aggregate success counts after an independent action verifier confirms an action. " +
                "It does not save command text, result text, chat transcripts, screen contents, audio or credentials. " +
                "Sensitive or unverified outcomes are ignored. User-approved corrections remain separately editable.\n\n" +
                "Learned context:\n$learned"
            )
            .setItems(options) { _, which ->
                when (which) {
                    0 -> {
                        JarvisSelfImprovement.setEnabled(this, !enabled)
                        Toast.makeText(
                            this,
                            "Verified outcome learning ${if (enabled) "disabled" else "enabled"}.",
                            Toast.LENGTH_SHORT
                        ).show()
                        selfImprovementSettings()
                    }
                    1 -> editSelfImprovementLesson(null)
                    2 -> manageSelfImprovementLessons()
                    3 -> AlertDialog.Builder(this)
                        .setMessage("Clear all local action feedback and learned corrections from this device?")
                        .setNegativeButton("Cancel", null)
                        .setPositiveButton("Clear") { _, _ ->
                            JarvisSelfImprovement.clear(this)
                            Toast.makeText(this, "Local self-improvement data cleared.", Toast.LENGTH_SHORT).show()
                        }.show()
                }
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun manageSelfImprovementLessons() {
        val lessons = JarvisSelfImprovement.lessons(this)
        if (lessons.isEmpty()) {
            AlertDialog.Builder(this).setTitle("Learned Corrections")
                .setMessage("No user-approved corrections saved yet.")
                .setPositiveButton("Add correction") { _, _ -> editSelfImprovementLesson(null) }
                .setNegativeButton("Close", null).show()
            return
        }
        AlertDialog.Builder(this).setTitle("Select a correction")
            .setItems(lessons.toTypedArray()) { _, index -> editSelfImprovementLesson(index) }
            .setPositiveButton("Close", null)
            .show()
    }

    private fun editSelfImprovementLesson(index: Int?) {
        val existing = index?.let { JarvisSelfImprovement.lessons(this).getOrNull(it) }.orEmpty()
        val editor = EditText(this).apply {
            setText(existing)
            minLines = 3
            maxLines = 8
            gravity = android.view.Gravity.TOP
            inputType = android.text.InputType.TYPE_CLASS_TEXT or
                android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            hint = "Example: When I say WhatsApp, open WhatsApp Business if that is the only installed version."
        }
        val builder = AlertDialog.Builder(this)
            .setTitle(if (index == null) "Add a correction JARVIS should learn" else "Edit learned correction")
            .setMessage("Only save non-sensitive guidance. This correction stays on this phone and is added to future AI context.")
            .setView(editor)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Save") { _, _ ->
                val saved = if (index == null) JarvisSelfImprovement.addLesson(this, editor.text.toString())
                    else JarvisSelfImprovement.updateLesson(this, index, editor.text.toString())
                Toast.makeText(this, if (saved) "Correction saved locally." else "Could not save. Check the text or 30-item limit.", Toast.LENGTH_LONG).show()
            }
        if (index != null) {
            builder.setNeutralButton("Delete") { _, _ ->
                AlertDialog.Builder(this).setMessage("Delete this learned correction?")
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Delete") { _, _ ->
                        JarvisSelfImprovement.deleteLesson(this, index)
                        Toast.makeText(this, "Correction deleted.", Toast.LENGTH_SHORT).show()
                    }.show()
            }
        }
        builder.show()
    }

    private fun manageRoleRules() {
        val options = arrayOf(
            "Edit JARVIS AI Role / Personality",
            "Edit My User Role",
            "View / Edit / Enable / Delete Rules",
            "Add a new Rule",
            "Reset JARVIS AI Role to default",
            "Clear My User Role"
        )
        AlertDialog.Builder(this)
            .setTitle("JARVIS Roles & Rules")
            .setMessage("Roles and rules are stored locally on this device. User rules have priority over the configurable AI persona.")
            .setItems(options) { _, which ->
                when (which) {
                    0 -> editRole("JARVIS AI Role", JarvisRoleRules.aiRole(this), true)
                    1 -> editRole("My User Role", JarvisRoleRules.userRole(this), false)
                    2 -> manageRulesList()
                    3 -> editRule(null)
                    4 -> AlertDialog.Builder(this)
                        .setMessage("Reset the JARVIS AI persona to its built-in default?")
                        .setNegativeButton("Cancel", null)
                        .setPositiveButton("Reset") { _, _ ->
                            JarvisRoleRules.setAiRole(this, "")
                            Toast.makeText(this, "JARVIS AI role reset to default.", Toast.LENGTH_SHORT).show()
                        }.show()
                    5 -> AlertDialog.Builder(this)
                        .setMessage("Clear your saved user role and preferences?")
                        .setNegativeButton("Cancel", null)
                        .setPositiveButton("Clear") { _, _ ->
                            JarvisRoleRules.setUserRole(this, "")
                            Toast.makeText(this, "User role cleared.", Toast.LENGTH_SHORT).show()
                        }.show()
                }
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun editRole(title: String, current: String, aiRole: Boolean) {
        val editor = EditText(this).apply {
            setText(current)
            minLines = 5
            maxLines = 12
            gravity = android.view.Gravity.TOP
            inputType = android.text.InputType.TYPE_CLASS_TEXT or
                android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            hint = if (aiRole) "Describe JARVIS's role, thinking style and behavior" else "Describe your role, preferences and how JARVIS should assist you"
        }
        AlertDialog.Builder(this).setTitle(title).setView(editor)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Save Role") { _, _ ->
                val value = editor.text.toString().trim()
                if (aiRole) JarvisRoleRules.setAiRole(this, value)
                else JarvisRoleRules.setUserRole(this, value)
                Toast.makeText(this, "Role saved locally.", Toast.LENGTH_SHORT).show()
            }.show()
    }

    private fun manageRulesList() {
        val rules = JarvisRoleRules.listRules(this)
        if (rules.isEmpty()) {
            AlertDialog.Builder(this).setTitle("JARVIS Rules")
                .setMessage("No custom rules yet. Add a rule to define how JARVIS should behave.")
                .setPositiveButton("Add Rule") { _, _ -> editRule(null) }
                .setNegativeButton("Close", null).show()
            return
        }
        val labels = rules.mapIndexed { index, rule ->
            "${index + 1}. [${rule.owner}] ${rule.title} · ${if (rule.enabled) "ON" else "OFF"}"
        }.toTypedArray()
        AlertDialog.Builder(this).setTitle("Select a Rule to Edit")
            .setItems(labels) { _, index -> editRule(rules[index]) }
            .setNeutralButton("Add Rule") { _, _ -> editRule(null) }
            .setNegativeButton("Close", null).show()
    }

    private fun editRule(existing: JarvisRoleRules.Rule?) {
        val titleInput = EditText(this).apply {
            hint = "Rule title"
            setText(existing?.title.orEmpty())
        }
        val instructionInput = EditText(this).apply {
            hint = "Write the exact behavior JARVIS should follow"
            setText(existing?.instruction.orEmpty())
            minLines = 4
            maxLines = 10
            gravity = android.view.Gravity.TOP
            inputType = android.text.InputType.TYPE_CLASS_TEXT or
                android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        }
        val owner = Spinner(this).apply {
            adapter = ArrayAdapter(this@AssistantToolsActivity, android.R.layout.simple_spinner_dropdown_item, arrayOf("USER", "AI"))
            setSelection(if (existing?.owner == "AI") 1 else 0)
        }
        val enabled = android.widget.CheckBox(this).apply {
            text = "Rule enabled"
            isChecked = existing?.enabled ?: true
        }
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(28, 8, 28, 8)
            addView(titleInput)
            addView(instructionInput)
            addView(TextView(this@AssistantToolsActivity).apply { text = "Rule owner" })
            addView(owner)
            addView(enabled)
        }
        val builder = AlertDialog.Builder(this).setTitle(if (existing == null) "Add JARVIS Rule" else "Edit JARVIS Rule")
            .setView(layout)
            .setPositiveButton("Save") { _, _ ->
                val title = titleInput.text.toString().trim()
                val instruction = instructionInput.text.toString().trim()
                if (title.isBlank() || instruction.isBlank()) {
                    Toast.makeText(this, "Enter both a rule title and instruction.", Toast.LENGTH_LONG).show()
                } else {
                    val saved = if (existing == null) {
                        JarvisRoleRules.addRule(this, title, instruction, owner.selectedItem.toString()) != null
                    } else {
                        JarvisRoleRules.updateRule(this, existing.id, title, instruction, enabled.isChecked, owner.selectedItem.toString())
                    }
                    Toast.makeText(this, if (saved) "Rule saved locally." else "Could not save rule (maximum 100 rules).", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("Cancel", null)
        if (existing != null) {
            builder.setNeutralButton("Delete") { _, _ ->
                AlertDialog.Builder(this).setMessage("Delete rule '${existing.title}'?")
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Delete") { _, _ ->
                        JarvisRoleRules.deleteRule(this, existing.id)
                        Toast.makeText(this, "Rule deleted.", Toast.LENGTH_SHORT).show()
                    }.show()
            }
        }
        builder.show()
    }

    private fun chooseFile() {
        startActivityForResult(
            Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                type = "*/*"
                putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("text/plain", "application/pdf"))
                putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
                addCategory(Intent.CATEGORY_OPENABLE)
            }, 7201
        )
    }

    private fun importedDocuments(): org.json.JSONArray {
        val raw = toolsPrefs.getString("imported_documents_v1", "[]").orEmpty()
        return runCatching { org.json.JSONArray(raw) }.getOrElse { org.json.JSONArray() }
    }

    private fun saveImportedDocuments(documents: org.json.JSONArray) {
        val combined = buildString {
            for (index in 0 until documents.length()) {
                val item = documents.optJSONObject(index) ?: continue
                append("DOCUMENT: ").append(item.optString("name", "Imported document")).append("\n")
                append(item.optString("text")).append("\n\n")
            }
        }
        toolsPrefs.edit()
            .putString("imported_documents_v1", documents.toString())
            .putString("pending_file_context", if (combined.isBlank()) "" else
                "User-selected local documents. Use relevant documents as sources, distinguish them by filename, and say when information is not present.\n\n" + combined.take(120000))
            .apply()
        if (JarvisSemanticModelManager.isInstalled(this)) JarvisSemanticIndexWorker.enqueue(this)
    }

    private fun manageImportedDocuments() {
        val docs = importedDocuments()
        if (docs.length() == 0) {
            AlertDialog.Builder(this).setMessage("No imported documents. Choose up to five text files or PDFs. They remain local to this phone.")
                .setPositiveButton("OK", null).show()
            return
        }
        val labels = Array(docs.length()) { i ->
            val item = docs.optJSONObject(i)
            (i + 1).toString() + ". " + item?.optString("name", "Document") +
                " (" + (item?.optString("text")?.length ?: 0) + " characters)"
        }
        AlertDialog.Builder(this).setTitle("Imported local documents")
            .setItems(labels) { _, index ->
                val item = docs.optJSONObject(index) ?: return@setItems
                AlertDialog.Builder(this).setTitle(item.optString("name"))
                    .setMessage("This document stays on this phone. JARVIS retrieves only the most relevant excerpts for each question. Remove it?")
                    .setNegativeButton("Keep", null)
                    .setPositiveButton("Remove") { _, _ ->
                        val remaining = org.json.JSONArray()
                        for (i in 0 until docs.length()) if (i != index) remaining.put(docs.getJSONObject(i))
                        saveImportedDocuments(remaining)
                        Toast.makeText(this, "Document removed from ChatWork context.", Toast.LENGTH_SHORT).show()
                    }.show()
            }
            .setNeutralButton("Remove all") { _, _ ->
                AlertDialog.Builder(this).setMessage("Remove all imported document context?")
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Remove") { _, _ ->
                        saveImportedDocuments(org.json.JSONArray())
                        Toast.makeText(this, "All imported documents removed.", Toast.LENGTH_SHORT).show()
                    }.show()
            }
            .setNegativeButton("Close", null).show()
    }

    @Deprecated("Legacy result callback for compatibility")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == 7202) {
            if (resultCode != RESULT_OK || data?.data == null) return
            val uri = data.data!!
            val nameColumn = android.provider.ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME
            val numberColumn = android.provider.ContactsContract.CommonDataKinds.Phone.NUMBER
            runCatching {
                contentResolver.query(uri, arrayOf(nameColumn, numberColumn), null, null, null)?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val name = cursor.getString(cursor.getColumnIndexOrThrow(nameColumn))
                        val number = cursor.getString(cursor.getColumnIndexOrThrow(numberColumn))
                        AlertDialog.Builder(this)
                            .setTitle("Call $name?")
                            .setMessage("$number\nJARVIS will open the dialer. You must review and tap Call.")
                            .setNegativeButton("Cancel", null)
                            .setPositiveButton("Open Dialer") { _, _ ->
                                startActivity(Intent(Intent.ACTION_DIAL,
                                    android.net.Uri.parse("tel:" + android.net.Uri.encode(number))))
                            }.show()
                    }
                }
            }.onFailure { Toast.makeText(this, "Could not read the selected contact.", Toast.LENGTH_LONG).show() }
            return
        }
        if (requestCode != 7201 || resultCode != RESULT_OK || data == null) return
        val selectedUris = buildList {
            val clip = data.clipData
            if (clip != null) {
                for (i in 0 until clip.itemCount) clip.getItemAt(i).uri?.let(::add)
            } else data.data?.let(::add)
        }.distinct()
        if (selectedUris.isEmpty()) return
        val existing = importedDocuments()
        if (existing.length() + selectedUris.size > 5) {
            AlertDialog.Builder(this).setMessage("ChatWork supports up to five imported documents. Remove an existing document before adding more.")
                .setPositiveButton("OK", null).show()
            return
        }
        Thread {
            try {
                val imported = mutableListOf<Pair<String, String>>()
                var totalChars = (0 until existing.length()).sumOf {
                    existing.optJSONObject(it)?.optString("text")?.length ?: 0
                }
                for (uri in selectedUris) {
                    val mimeType = contentResolver.getType(uri).orEmpty().lowercase()
                    val isPdf = mimeType == "application/pdf" || uri.toString().lowercase().endsWith(".pdf")
                    val extracted = if (isPdf) {
                        val bytes = contentResolver.openInputStream(uri)?.use { input ->
                            val output = java.io.ByteArrayOutputStream()
                            val buffer = ByteArray(8192)
                            var total = 0
                            while (true) {
                                val count = input.read(buffer)
                                if (count < 0) break
                                total += count
                                require(total <= 20 * 1024 * 1024) { "A PDF exceeds the 20 MB import limit." }
                                output.write(buffer, 0, count)
                            }
                            output.toByteArray()
                        } ?: throw IllegalStateException("Unable to read selected PDF.")
                        com.tom_roush.pdfbox.android.PDFBoxResourceLoader.init(applicationContext)
                        val document = com.tom_roush.pdfbox.pdmodel.PDDocument.load(bytes)
                        try {
                            require(document.numberOfPages <= 40) { "A PDF exceeds the 40-page limit." }
                            com.tom_roush.pdfbox.text.PDFTextStripper().apply {
                                startPage = 1
                                endPage = document.numberOfPages
                            }.getText(document).take(120001)
                        } finally {
                            document.close()
                        }
                    } else {
                        contentResolver.openInputStream(uri)?.use { stream ->
                            BufferedReader(InputStreamReader(stream)).use { reader ->
                                val buffer = CharArray(8192)
                                val result = StringBuilder()
                                while (result.length <= 120000) {
                                    val count = reader.read(buffer, 0, (120001 - result.length).coerceAtMost(buffer.size))
                                    if (count < 0) break
                                    result.append(buffer, 0, count)
                                }
                                result.toString()
                            }
                        } ?: throw IllegalStateException("Unable to read selected text file.")
                    }
                    require(extracted.isNotBlank()) { "No selectable text was found. Scanned/image-only PDFs still need OCR." }
                    val name = contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                        val column = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                        if (column >= 0 && cursor.moveToFirst()) cursor.getString(column) else null
                    } ?: if (isPdf) "Imported PDF" else "Imported text file"
                    totalChars += extracted.length
                    require(totalChars <= 120000) { "Combined imported documents exceed the 120,000-character chat-context limit." }
                    imported.add(name to extracted)
                }
                val merged = org.json.JSONArray()
                for (i in 0 until existing.length()) merged.put(existing.getJSONObject(i))
                imported.forEach { (name, text) ->
                    merged.put(org.json.JSONObject().put("name", name).put("text", text))
                }
                saveImportedDocuments(merged)
                runOnUiThread {
                    AlertDialog.Builder(this).setMessage(
                        imported.size.toString() + " document(s) imported. Total stored text: " + totalChars +
                            " characters. They will be included in your next offline AI chat. Manage or remove them anytime in Assistant Tools."
                    ).setPositiveButton("OK", null).show()
                }
            } catch (failure: Exception) {
                runOnUiThread {
                    AlertDialog.Builder(this).setMessage("Could not import documents: " +
                        (failure.message ?: failure.javaClass.simpleName))
                        .setPositiveButton("OK", null).show()
                }
            }
        }.start()
    }

    private fun scheduleReminder() {
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 7202)
            Toast.makeText(this, "Allow notifications, then schedule your reminder again.", Toast.LENGTH_LONG).show()
            return
        }
        val title = EditText(this).apply { hint = "Reminder title" }
        val date = DatePicker(this)
        val time = TimePicker(this).apply { setIs24HourView(true) }
        val repeat = Spinner(this).apply {
            adapter = ArrayAdapter(this@AssistantToolsActivity, android.R.layout.simple_spinner_dropdown_item, listOf("Does not repeat", "Every day", "Every week"))
        }
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(title)
            addView(date)
            addView(time)
            addView(TextView(this@AssistantToolsActivity).apply { text = "Repeat" })
            addView(repeat)
        }
        AlertDialog.Builder(this).setTitle("Schedule reminder").setView(layout)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Schedule") { _, _ ->
                val calendar = Calendar.getInstance().apply {
                    set(date.year, date.month, date.dayOfMonth, time.hour, time.minute, 0)
                    set(Calendar.SECOND, 0)
                }
                if (calendar.timeInMillis <= System.currentTimeMillis()) {
                    Toast.makeText(this, "Choose a future time.", Toast.LENGTH_LONG).show()
                    return@setPositiveButton
                }
                val reminderTitle = title.text.toString().ifBlank { "ChatWork reminder" }
                val repeatMode = when (repeat.selectedItemPosition) { 1 -> "daily"; 2 -> "weekly"; else -> "none" }
                val result = ChatWorkReminderScheduler.schedule(
                    this,
                    JarvisReminderParser.Reminder(reminderTitle, calendar.timeInMillis, repeatMode)
                )
                Toast.makeText(this, result.message, Toast.LENGTH_LONG).show()
            }.show()
    }

    private fun reminderIds(): MutableSet<String> =
        toolsPrefs.getStringSet("reminder_ids", emptySet()).orEmpty().toMutableSet()

    private fun manageReminders() {
        val entries = reminderIds().mapNotNull { id ->
            val title = toolsPrefs.getString("reminder_title_" + id, null) ?: return@mapNotNull null
            val at = toolsPrefs.getLong("reminder_at_" + id, 0L)
            val repeat = toolsPrefs.getString("reminder_repeat_" + id, "none") ?: "none"
            Triple(id, title + if (repeat == "none") "" else " (" + repeat + ")", at)
        }.sortedBy { it.third }
        if (entries.isEmpty()) {
            AlertDialog.Builder(this).setTitle("Scheduled reminders")
                .setMessage("No upcoming ChatWork reminders.")
                .setPositiveButton("OK", null).show()
            return
        }
        val formatter = java.text.DateFormat.getDateTimeInstance(
            java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT
        )
        val labels = entries.map {
            it.second + "\n" + formatter.format(java.util.Date(it.third))
        }.toTypedArray()
        AlertDialog.Builder(this).setTitle("Scheduled reminders")
            .setItems(labels) { _, index -> manageReminder(entries[index]) }
            .setNegativeButton("Done", null).show()
    }

    private fun manageReminder(item: Triple<String, String, Long>) {
        AlertDialog.Builder(this).setTitle(item.second)
            .setMessage("Scheduled for " + java.text.DateFormat.getDateTimeInstance().format(java.util.Date(item.third)))
            .setNegativeButton("Close", null)
            .setPositiveButton("Edit") { _, _ -> editReminder(item) }
            .setNeutralButton("Cancel reminder") { _, _ ->
                val id = item.first.toIntOrNull() ?: return@setNeutralButton
                val intent = Intent(this, ChatWorkReminderReceiver::class.java).putExtra("id", id)
                val pending = PendingIntent.getBroadcast(
                    this, id, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                (getSystemService(ALARM_SERVICE) as AlarmManager).cancel(pending)
                pending.cancel()
                val ids = reminderIds().apply { remove(item.first) }
                toolsPrefs.edit().remove("reminder_title_" + id).remove("reminder_at_" + id).remove("reminder_repeat_" + id)
                    .putStringSet("reminder_ids", ids).apply()
                Toast.makeText(this, "Reminder cancelled.", Toast.LENGTH_SHORT).show()
                manageReminders()
            }.show()
    }

    private fun editReminder(item: Triple<String, String, Long>) {
        val id = item.first.toIntOrNull() ?: return
        val titleInput = EditText(this).apply {
            setText(toolsPrefs.getString("reminder_title_" + id, item.second))
            hint = "Reminder title"
        }
        val calendar = Calendar.getInstance().apply {
            timeInMillis = item.third
        }
        val date = DatePicker(this).apply {
            updateDate(calendar.get(Calendar.YEAR), calendar.get(Calendar.MONTH), calendar.get(Calendar.DAY_OF_MONTH))
        }
        val time = TimePicker(this).apply {
            setIs24HourView(true)
            hour = calendar.get(Calendar.HOUR_OF_DAY)
            minute = calendar.get(Calendar.MINUTE)
        }
        val repeatModes = listOf("Does not repeat", "Every day", "Every week")
        val repeat = Spinner(this).apply {
            adapter = ArrayAdapter(this@AssistantToolsActivity, android.R.layout.simple_spinner_dropdown_item, repeatModes)
            setSelection(when (toolsPrefs.getString("reminder_repeat_" + id, "none")) {
                "daily" -> 1
                "weekly" -> 2
                else -> 0
            })
        }
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(titleInput)
            addView(date)
            addView(time)
            addView(TextView(this@AssistantToolsActivity).apply { text = "Repeat" })
            addView(repeat)
        }
        AlertDialog.Builder(this).setTitle("Edit reminder").setView(layout)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Save") { _, _ ->
                val next = Calendar.getInstance().apply {
                    set(date.year, date.month, date.dayOfMonth, time.hour, time.minute, 0)
                    set(Calendar.SECOND, 0)
                }
                if (next.timeInMillis <= System.currentTimeMillis()) {
                    Toast.makeText(this, "Choose a future time.", Toast.LENGTH_LONG).show()
                    return@setPositiveButton
                }
                val reminderTitle = titleInput.text.toString().ifBlank { "ChatWork reminder" }
                val repeatMode = when (repeat.selectedItemPosition) { 1 -> "daily"; 2 -> "weekly"; else -> "none" }
                val alarmIntent = Intent(this, ChatWorkReminderReceiver::class.java)
                    .putExtra("id", id).putExtra("title", reminderTitle)
                val pending = PendingIntent.getBroadcast(
                    this, id, alarmIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                val alarm = getSystemService(ALARM_SERVICE) as AlarmManager
                alarm.cancel(pending)
                pending.cancel()
                val scheduled = ChatWorkReminderScheduler.scheduleExisting(this, id, reminderTitle, next.timeInMillis)
                if (!scheduled) {
                    Toast.makeText(this, "Android could not schedule this reminder.", Toast.LENGTH_LONG).show()
                    return@setPositiveButton
                }
                toolsPrefs.edit().putString("reminder_title_" + id, reminderTitle)
                    .putLong("reminder_at_" + id, next.timeInMillis)
                    .putString("reminder_repeat_" + id, repeatMode).commit()
                Toast.makeText(this, "Reminder updated.", Toast.LENGTH_SHORT).show()
                manageReminders()
            }.show()
    }


    /** Opens the calendar editor; no calendar read/write permission is requested. */
    private fun addCalendarEvent() {
        val title = EditText(this).apply { hint = "Event title" }
        val date = DatePicker(this)
        val time = TimePicker(this).apply { setIs24HourView(true) }
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(title)
            addView(date)
            addView(time)
        }
        AlertDialog.Builder(this).setTitle("Add calendar event").setView(layout)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Continue") { _, _ ->
                val start = Calendar.getInstance().apply {
                    set(date.year, date.month, date.dayOfMonth, time.hour, time.minute, 0)
                    set(Calendar.SECOND, 0)
                    set(Calendar.MILLISECOND, 0)
                }
                if (start.timeInMillis <= System.currentTimeMillis()) {
                    Toast.makeText(this, "Choose a future date and time.", Toast.LENGTH_LONG).show()
                    return@setPositiveButton
                }
                val eventTitle = title.text.toString().trim().take(160)
                if (eventTitle.isBlank()) {
                    Toast.makeText(this, "Enter an event title.", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                val end = start.timeInMillis + 60L * 60L * 1000L
                val insert = Intent(Intent.ACTION_INSERT).apply {
                    data = android.provider.CalendarContract.Events.CONTENT_URI
                    putExtra(android.provider.CalendarContract.Events.TITLE, eventTitle)
                    putExtra(android.provider.CalendarContract.EXTRA_EVENT_BEGIN_TIME, start.timeInMillis)
                    putExtra(android.provider.CalendarContract.EXTRA_EVENT_END_TIME, end)
                    putExtra(android.provider.CalendarContract.Events.AVAILABILITY,
                        android.provider.CalendarContract.Events.AVAILABILITY_BUSY)
                }
                try {
                    if (insert.resolveActivity(packageManager) != null) startActivity(insert)
                    else Toast.makeText(this, "No calendar app is available on this phone.", Toast.LENGTH_LONG).show()
                } catch (_: Exception) {
                    Toast.makeText(this, "Unable to open calendar app.", Toast.LENGTH_LONG).show()
                }
            }.show()
    }

    private fun showApps() {
        val pm = packageManager
        val apps = pm.queryIntentActivities(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0
        ).sortedBy { it.loadLabel(pm).toString().lowercase() }
        val labels = apps.map { it.loadLabel(pm).toString() }.toTypedArray()
        AlertDialog.Builder(this).setTitle("Choose installed app")
            .setItems(labels) { _, index ->
                val launch = pm.getLaunchIntentForPackage(apps[index].activityInfo.packageName)
                if (launch != null) {
                    try { startActivity(launch) }
                    catch (_: Exception) { Toast.makeText(this, "Unable to open app.", Toast.LENGTH_SHORT).show() }
                }
            }.setNegativeButton("Cancel", null).show()
    }
}

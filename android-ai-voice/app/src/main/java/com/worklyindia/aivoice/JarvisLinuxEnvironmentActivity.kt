package com.worklyindia.aivoice

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.StatFs
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** Single-app Linux runtime and terminal UI. No Termux companion is used. */
class JarvisLinuxEnvironmentActivity : Activity() {
    private val runner by lazy { JarvisLinuxCommandRunner(this) }
    private val worker = Executors.newSingleThreadExecutor()
    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    private lateinit var status: TextView
    private lateinit var output: TextView
    private lateinit var progress: ProgressBar
    private lateinit var installButton: Button
    private lateinit var toolsButton: Button
    private lateinit var terminalButton: Button
    private lateinit var commandInput: EditText
    private lateinit var codingTaskInput: EditText
    private lateinit var codingTaskButton: Button
    private lateinit var codingCancelButton: Button
    private val codingCancellation = AtomicBoolean(false)
    private var codingTaskRunning = false
    private var measuredRootfsSizeMb: Long? = null
    private var rootfsSizeScanAttempted = false
    private var activeJournalId: String? = null
    private var terminal: id.or.oo.pr.engine.ProotLauncher.Session? = null
    private var installing = false
    private var installingTools = false

    private val ink get() = ChatWorkTheme.color(this, 0xFF171816.toInt())
    private val muted get() = ChatWorkTheme.color(this, 0xFF5F605A.toInt())
    private val canvas get() = ChatWorkTheme.color(this, 0xFFF2F2EF.toInt())
    private val surface get() = ChatWorkTheme.color(this, 0xFFFFFFFF.toInt())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ChatWorkTheme.applyWindow(this)
        render()
        refreshState()
        if (intent.getBooleanExtra(EXTRA_AUTO_INSTALL, false)) {
            // The Download Model button is already an explicit user request to install Debian.
            // Start the download directly instead of showing a second confirmation dialog.
            intent.removeExtra(EXTRA_AUTO_INSTALL)
            main.post { installDebian() }
        }
    }

    private fun render() {
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(canvas) }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(8), dp(14), dp(8))
        }
        header.addView(TextView(this).apply {
            text = "‹"; textSize = 34f; setTextColor(ink); gravity = Gravity.CENTER
            setOnClickListener { finish() }
        }, LinearLayout.LayoutParams(dp(44), dp(48)))
        header.addView(TextView(this).apply {
            text = "Linux Environment"; textSize = 19f
            typeface = android.graphics.Typeface.DEFAULT_BOLD; setTextColor(ink)
        })
        root.addView(header)

        val scroll = ScrollView(this).apply { isFillViewport = true; isVerticalScrollBarEnabled = false }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(12), dp(16), dp(28))
        }
        scroll.addView(content)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))

        content.addView(sectionTitle("JARVIS Coding Environment"))
        content.addView(body("Debian ARM64 runs inside ChatWork's private storage. ChatWork remains one app; no Termux installation and no Android root are required."))
        status = TextView(this).apply {
            textSize = 14f; setTextColor(muted); setPadding(dp(14), dp(14), dp(14), dp(14)); setBackgroundColor(surface)
        }
        content.addView(status, match().apply { bottomMargin = dp(12) })
        progress = ProgressBar(this).apply { visibility = View.GONE; isIndeterminate = true }
        content.addView(progress, match().apply { bottomMargin = dp(10) })
        installButton = button("Download Linux Environment") { confirmInstall() }
        content.addView(installButton, match())
        toolsButton = button("Install Development Tools") { confirmTools() }
        content.addView(toolsButton, match())
        terminalButton = button("Open Linux Terminal") { openTerminal() }
        content.addView(terminalButton, match())

        content.addView(sectionTitle("JARVIS Coding Workspace"))
        content.addView(body("Describe a coding task. JARVIS will plan steps, write files in its private workspace, run commands, inspect errors and verify required checks. Routine file edits, local builds/tests and reviewed allowlisted apt packages run automatically. External network access, publishing, arbitrary shells and destructive actions still ask for approval."))
        content.addView(body("Workspace: /root/chatwork-workspace inside Debian."))
        content.addView(body("Task instructions, reviewed code chunks and command output are sent to your configured JARVIS AI provider. Do not include passwords or private keys. Android APK builds may need remote CI because Android SDK build tools are not bundled for ARM64."))
        codingTaskInput = EditText(this).apply {
            hint = "Example: Create a Python calculator, add tests and run them."
            minLines = 3
            gravity = Gravity.TOP
            setTextColor(ink)
            setHintTextColor(muted)
        }
        content.addView(codingTaskInput, match())
        content.addView(button("Manage JARVIS AI APIs") {
            startActivity(Intent(this, JarvisApiManagerActivity::class.java))
        }, match())
        codingTaskButton = button("Run JARVIS Coding Task") { runCodingTask() }
        content.addView(codingTaskButton, match())
        codingCancelButton = button("Cancel Current Operation") {
            codingCancellation.set(true)
            append("Cancellation requested. The active Linux operation will be stopped.")
        }.apply { visibility = View.GONE }
        content.addView(codingCancelButton, match())
        content.addView(sectionTitle("Terminal Output"))
        output = TextView(this).apply {
            textSize = 12f; typeface = android.graphics.Typeface.MONOSPACE; setTextColor(ink)
            setPadding(dp(12), dp(12), dp(12), dp(12)); setBackgroundColor(surface); minHeight = dp(150)
            text = "Linux output will appear here."
        }
        content.addView(output, match().apply { bottomMargin = dp(10) })
        commandInput = EditText(this).apply {
            hint = "Enter Linux command"; setSingleLine(true); setTextColor(ink); setHintTextColor(muted)
            setOnEditorActionListener { _, _, _ -> sendCommand(); true }
        }
        content.addView(commandInput, match())
        content.addView(button("Send Command") { sendCommand() }, match())
        content.addView(button("Close Terminal Session") { closeTerminal() }, match())
        setContentView(root)
    }

    private fun startForegroundJournal(title: String): String {
        val active = JarvisAgentTaskManager.current(this)
        check(active?.state != JarvisAgentTaskManager.State.RUNNING) {
            "Another JARVIS task is already active. Stop or resume it before starting a new Linux operation."
        }
        if (active?.state == JarvisAgentTaskManager.State.PAUSED) JarvisAgentTaskManager.discardPaused(this)
        val task = JarvisAgentTaskManager.start(this, title.take(900), listOf(title.take(180)))
        JarvisAgentTaskManager.markStepRunning(this, 0)
        activeJournalId = task.id
        JarvisTaskForegroundService.start(this)
        return task.id
    }

    private fun isJournalCancelled(taskId: String): Boolean =
        JarvisAgentTaskManager.current(this)?.let {
            it.id == taskId && it.state == JarvisAgentTaskManager.State.CANCELLED
        } == true

    private fun finishForegroundJournal(taskId: String, success: Boolean, detail: String, cancelled: Boolean = false) {
        val current = JarvisAgentTaskManager.current(this) ?: return
        if (current.id != taskId) return
        if (current.state != JarvisAgentTaskManager.State.RUNNING) {
            if (activeJournalId == taskId) activeJournalId = null
            return
        }
        if (cancelled) {
            JarvisAgentTaskManager.cancel(this)
        } else {
            JarvisAgentTaskManager.markStepResult(this, 0, success, detail.take(800))
            if (success) JarvisAgentTaskManager.complete(this) else JarvisAgentTaskManager.fail(this, detail.take(800))
        }
        if (activeJournalId == taskId) activeJournalId = null
    }

    private fun confirmInstall() {
        if (installing) return
        if (Build.VERSION.SDK_INT < 28) {
            Toast.makeText(this, "Embedded Linux requires Android 9 or later.", Toast.LENGTH_LONG).show()
            return
        }
        if (runner.isDebianInstalled()) { refreshState(); return }
        AlertDialog.Builder(this)
            .setTitle("Download Debian ARM64?")
            .setMessage("ChatWork will download and install Debian into its private app storage. This needs an internet connection and additional storage. The exact installed size will be measured on this phone after installation. Mobile data charges may apply.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Download & Install") { _, _ -> installDebian() }
            .show()
    }

    private fun installDebian() {
        if (installing) return
        val journalId = runCatching { startForegroundJournal("Install Debian Linux environment") }.getOrElse {
            Toast.makeText(this, it.message ?: "Another JARVIS task is active.", Toast.LENGTH_LONG).show()
            return
        }
        codingCancellation.set(false)
        installing = true; setBusy(true); append("Preparing the verified embedded PRoot runtime…")
        worker.execute {
            val result = runCatching {
                runner.installDebian(::appendOnMain, JarvisAgentCancellation {
                    codingCancellation.get() || isJournalCancelled(journalId)
                })
            }
            main.post {
                installing = false; setBusy(false)
                result.onSuccess { code ->
                    val success = code == 0 && runner.isDebianInstalled()
                    if (success) {
                        append("Debian ARM64 installed and detected.")
                        measuredRootfsSizeMb = null
                        rootfsSizeScanAttempted = false
                    } else append("Debian installation did not complete successfully (exit " + code + ").")
                    finishForegroundJournal(journalId, success, "Debian installer exit code " + code,
                        cancelled = codingCancellation.get() || isJournalCancelled(journalId))
                    refreshState()
                }.onFailure {
                    val cancelled = codingCancellation.get() || isJournalCancelled(journalId)
                    append(if (cancelled) "Linux installation cancelled." else "Linux setup failed: " + (it.message ?: it.javaClass.simpleName))
                    finishForegroundJournal(journalId, false, it.message ?: "Linux installation failed.", cancelled)
                    refreshState()
                }
            }
        }
    }

    private fun confirmTools() {
        if (!runner.isDebianInstalled()) { Toast.makeText(this, "Install Debian first.", Toast.LENGTH_LONG).show(); return }
        AlertDialog.Builder(this)
            .setTitle("Install development tools?")
            .setMessage("Install Python 3, Git, Node.js/npm, Java, Gradle, Clang/CMake, SQLite and build tools. This downloads packages and may use mobile data.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Install") { _, _ -> installTools() }
            .show()
    }

    private fun installTools() {
        val journalId = runCatching { startForegroundJournal("Install JARVIS Linux development tools") }.getOrElse {
            Toast.makeText(this, it.message ?: "Another JARVIS task is active.", Toast.LENGTH_LONG).show()
            return
        }
        codingCancellation.set(false)
        installingTools = true
        setBusy(true)
        worker.execute {
            val result = runCatching {
                runner.installPackages(
                    listOf("python3", "python3-pip", "git", "nodejs", "npm", "default-jdk",
                        "gradle", "clang", "cmake", "sqlite3", "make", "curl", "wget",
                        "unzip", "zip", "build-essential", "pkg-config"),
                    approved = true,
                    cancellation = JarvisAgentCancellation { codingCancellation.get() || isJournalCancelled(journalId) },
                    onOutput = ::appendOnMain
                )
            }
            main.post {
                installingTools = false
                setBusy(false)
                result.onSuccess { report ->
                    val success = report.exitCode == 0
                    append(if (success) "Development tools installation completed." else "Package installation failed (exit " + report.exitCode + ").")
                    finishForegroundJournal(journalId, success, "Development tools installer exit code " + report.exitCode,
                        cancelled = codingCancellation.get() || isJournalCancelled(journalId))
                }.onFailure {
                    val cancelled = codingCancellation.get() || isJournalCancelled(journalId)
                    append(if (cancelled) "Development tools installation cancelled." else "Package installation failed: " + (it.message ?: it.javaClass.simpleName))
                    finishForegroundJournal(journalId, false, it.message ?: "Package installation failed.", cancelled)
                }
                refreshState()
            }
        }
    }

    private fun runCodingTask() {
        if (codingTaskRunning) return
        if (!runner.isDebianInstalled()) {
            Toast.makeText(this, "Install Debian first.", Toast.LENGTH_LONG).show()
            return
        }
        if (terminal != null) {
            Toast.makeText(this, "Close the interactive terminal before starting an AI coding task.", Toast.LENGTH_LONG).show()
            return
        }
        val request = codingTaskInput.text.toString().trim()
        if (request.isBlank()) {
            codingTaskInput.error = "Describe the coding task."
            return
        }
        if (JarvisApiStore.entries(this).isEmpty()) {
            startActivity(Intent(this, JarvisApiManagerActivity::class.java))
            Toast.makeText(this, "Add a JARVIS AI provider first.", Toast.LENGTH_LONG).show()
            return
        }
        val journalId = runCatching { startForegroundJournal("JARVIS coding task") }.getOrElse {
            Toast.makeText(this, it.message ?: "Another JARVIS task is active.", Toast.LENGTH_LONG).show()
            return
        }
        codingCancellation.set(false)
        codingTaskRunning = true
        setBusy(true)
        append("JARVIS Coding Agent started.")
        worker.execute {
            val result = runCatching {
                val gate = object : JarvisConfirmationGate {
                    override fun isConfirmed(action: JarvisPlannedAction): Boolean = confirmSensitiveAction(action)
                }
                JarvisLinuxCodingAgent(
                    context = applicationContext,
                    confirmation = gate,
                    onProgress = ::appendOnMain,
                    onOutput = ::appendOnMain
                ).run(request, JarvisAgentCancellation { codingCancellation.get() || isJournalCancelled(journalId) })
            }
            main.post {
                codingTaskRunning = false
                setBusy(false)
                result.onSuccess { report ->
                    append("JARVIS result: " + report.outcome + " · verified actions: " + report.completedActions)
                    append(report.detail)
                    finishForegroundJournal(
                        journalId,
                        success = report.outcome == JarvisAgentOutcome.COMPLETED,
                        detail = report.detail,
                        cancelled = report.outcome == JarvisAgentOutcome.CANCELLED || codingCancellation.get() || isJournalCancelled(journalId)
                    )
                }.onFailure {
                    val cancelled = codingCancellation.get() || isJournalCancelled(journalId)
                    append(if (cancelled) "JARVIS coding task cancelled." else "JARVIS coding task failed: " + (it.message ?: it.javaClass.simpleName))
                    finishForegroundJournal(journalId, false, it.message ?: "Coding task failed.", cancelled)
                }
                refreshState()
            }
        }
    }

    private fun confirmSensitiveAction(action: JarvisPlannedAction): Boolean {
        val latch = CountDownLatch(1)
        var approved = false
        runOnUiThread {
            if (isFinishing || isDestroyed) {
                latch.countDown()
                return@runOnUiThread
            }
            val details = runCatching {
                val json = org.json.JSONObject(action.input)
                val args = json.optJSONArray("args")
                if (args != null) (0 until args.length()).joinToString(" ") { args.optString(it) }
                else json.optString("path", action.skillId)
            }.getOrDefault(action.skillId)
            AlertDialog.Builder(this)
                .setTitle("JARVIS needs your approval")
                .setMessage("Allow this sensitive Linux action?\n\n" + details.take(900) + "\n\nThis action may access the network, install packages, run a shell or change files.")
                .setNegativeButton("Deny") { _, _ -> approved = false; latch.countDown() }
                .setPositiveButton("Allow once") { _, _ -> approved = true; latch.countDown() }
                .setOnCancelListener { latch.countDown() }
                .show()
        }
        return try {
            val deadline = System.currentTimeMillis() + 90_000L
            while (!codingCancellation.get() && activeJournalId?.let { isJournalCancelled(it) } != true) {
                val remaining = deadline - System.currentTimeMillis()
                if (remaining <= 0L) return false
                if (latch.await(minOf(250L, remaining), TimeUnit.MILLISECONDS)) return approved
            }
            false
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            false
        }
    }

    private fun openTerminal() {
        if (!runner.isDebianInstalled()) { Toast.makeText(this, "Install Debian first.", Toast.LENGTH_LONG).show(); return }
        closeTerminal()
        val session = runCatching { runner.openTerminal() }.getOrNull()
        if (session == null) { Toast.makeText(this, "Could not start the Debian terminal.", Toast.LENGTH_LONG).show(); return }
        terminal = session; append("Debian terminal session started."); terminalButton.isEnabled = false
        worker.execute {
            val buffer = ByteArray(4096)
            while (terminal === session) {
                val count = runCatching { session.read(buffer) }.getOrDefault(-1)
                if (count < 0) break
                if (count > 0) appendOnMain(String(buffer, 0, count, Charsets.UTF_8))
            }
            main.post {
                if (terminal === session) {
                    terminal = null
                    append("Terminal session ended (exit " + (session.exitCode?.toString() ?: "unknown") + ").")
                    terminalButton.isEnabled = true
                }
            }
        }
    }

    private fun sendCommand() {
        val session = terminal ?: run { Toast.makeText(this, "Open the Linux terminal first.", Toast.LENGTH_SHORT).show(); return }
        val command = commandInput.text.toString()
        if (command.isBlank()) return
        commandInput.text.clear()
        session.write((command + "\n").toByteArray(Charsets.UTF_8))
    }

    private fun closeTerminal() {
        terminal?.close(); terminal = null
        if (::terminalButton.isInitialized) terminalButton.isEnabled = true
    }

    private fun refreshState() {
        val supported = Build.VERSION.SDK_INT >= 28
        val installed = supported && runCatching { runner.isDebianInstalled() }.getOrDefault(false)
        val available = runCatching { StatFs(filesDir.absolutePath).availableBytes / (1024L * 1024L) }.getOrNull()
        if (!installed) {
            measuredRootfsSizeMb = null
            rootfsSizeScanAttempted = false
        } else if (!rootfsSizeScanAttempted) {
            rootfsSizeScanAttempted = true
            worker.execute {
                val measured = runCatching { runner.installedSizeMb() }.getOrElse { -1L }
                main.post {
                    if (!isFinishing && !isDestroyed) {
                        measuredRootfsSizeMb = measured
                        refreshState()
                    }
                }
            }
        }
        status.text = buildString {
            append(if (installed) "Status: Debian ARM64 Ready" else "Status: Linux environment not installed")
            append("\nRuntime: embedded PRoot · ARM64")
            if (!supported) append("\nCompatibility: requires Android 9 or later")
            append("\nStorage: ChatWork private app storage")
            append("\nAvailable storage: " + (available?.let { it.toString() + " MB" } ?: "unavailable"))
            if (installed) append("\nDebian rootfs size: " + when {
                measuredRootfsSizeMb == null -> "measuring…"
                measuredRootfsSizeMb!! < 0L -> "unavailable"
                else -> measuredRootfsSizeMb.toString() + " MB"
            })
        }
        installButton.text = when {
            installed -> "Linux Environment Installed"
            !supported -> "Requires Android 9 or later"
            else -> "Download Linux Environment"
        }
        installButton.isEnabled = !installed && supported && !installing
        toolsButton.isEnabled = installed && !installing
        terminalButton.isEnabled = installed && terminal == null && !installing && !codingTaskRunning
        if (::codingTaskButton.isInitialized) codingTaskButton.isEnabled = installed && terminal == null && !installing && !codingTaskRunning
        if (::codingTaskInput.isInitialized) codingTaskInput.isEnabled = !installing && !codingTaskRunning
        if (::codingCancelButton.isInitialized) codingCancelButton.visibility = if (codingTaskRunning || installing || installingTools) View.VISIBLE else View.GONE
    }

    private fun setBusy(busy: Boolean) {
        progress.visibility = if (busy) View.VISIBLE else View.GONE
        installButton.isEnabled = !busy && !runner.isDebianInstalled()
        toolsButton.isEnabled = !busy && runner.isDebianInstalled()
        terminalButton.isEnabled = !busy && runner.isDebianInstalled() && terminal == null
        if (::codingTaskButton.isInitialized) codingTaskButton.isEnabled = !busy && runner.isDebianInstalled() && terminal == null
        if (::codingTaskInput.isInitialized) codingTaskInput.isEnabled = !busy
        if (::codingCancelButton.isInitialized) codingCancelButton.visibility = if (busy && (codingTaskRunning || installing || installingTools)) View.VISIBLE else View.GONE
    }

    private fun appendOnMain(value: String) { main.post { append(value) } }
    private fun append(value: String) {
        if (!::output.isInitialized) return
        output.text = (output.text.toString() + "\n" + value).takeLast(24_000)
    }
    private fun sectionTitle(value: String) = TextView(this).apply {
        text = value; textSize = 17f; typeface = android.graphics.Typeface.DEFAULT_BOLD
        setTextColor(ink); setPadding(0, dp(16), 0, dp(8))
    }
    private fun body(value: String) = TextView(this).apply {
        text = value; textSize = 13f; setTextColor(muted); setPadding(0, 0, 0, dp(12))
    }
    private fun button(value: String, action: () -> Unit) = JarvisUiStyle.styleButton(this, Button(this).apply {
        text = value; isAllCaps = false; setOnClickListener { action() }
    })
    private fun match() = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) }
    companion object {
        const val EXTRA_AUTO_INSTALL = "com.worklyindia.aivoice.EXTRA_AUTO_INSTALL_DEBIAN"
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    override fun onDestroy() {
        codingCancellation.set(true)
        closeTerminal(); worker.shutdownNow(); super.onDestroy()
    }
}
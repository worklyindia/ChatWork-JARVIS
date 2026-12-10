package com.worklyindia.aivoice

import android.app.Activity
import android.app.AlertDialog
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

/** Optional Termux companion setup. Termux is installed separately from its official source. */
class JarvisLinuxEnvironmentActivity : Activity() {
    private lateinit var root: LinearLayout
    private lateinit var status: TextView
    private val prefs by lazy { getSharedPreferences("jarvis_termux_bridge", MODE_PRIVATE) }
    private val ink get() = ChatWorkTheme.color(this, 0xFF171816.toInt())
    private val muted get() = ChatWorkTheme.color(this, 0xFF5F605A.toInt())
    private val surface get() = ChatWorkTheme.color(this, 0xFFFFFFFF.toInt())
    private val bg get() = ChatWorkTheme.color(this, 0xFFF2F2EF.toInt())

    private data class Tool(val id: String, val label: String, val detail: String)
    private val tools = listOf(
        Tool("python", "Python", "Python scripting and automation"),
        Tool("git", "Git", "GitHub clone, branch and commit"),
        Tool("nodejs", "Node.js", "JavaScript and web tooling"),
        Tool("clang", "Clang", "C / C++ compiler"),
        Tool("cmake", "CMake", "Native project configuration"),
        Tool("make", "Make", "Build automation"),
        Tool("openjdk-17", "OpenJDK 17", "Java and Kotlin build runtime"),
        Tool("gradle", "Gradle", "Android / JVM project builds"),
        Tool("openssh", "OpenSSH", "SSH client and key tools"),
        Tool("sqlite", "SQLite", "Local database CLI")
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ChatWorkTheme.applyWindow(this)
        render()
    }

    override fun onResume() {
        super.onResume()
        if (::status.isInitialized) refreshStatus()
    }

    private fun render() {
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(12), dp(18), dp(24))
            setBackgroundColor(bg)
        }
        val header = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        header.addView(TextView(this).apply {
            text = "‹"; textSize = 32f; setTextColor(ink); gravity = Gravity.CENTER
            setOnClickListener { finish() }
        }, LinearLayout.LayoutParams(dp(44), dp(48)))
        header.addView(TextView(this).apply {
            text = "JARVIS Linux Environment"; textSize = 19f; setTextColor(ink); typeface = Typeface.DEFAULT_BOLD
        })
        root.addView(header)

        val scroll = ScrollView(this)
        val content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(8), 0, dp(12)) }
        scroll.addView(content)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))

        content.addView(title("Termux coding workspace"))
        content.addView(hint("Use the official Termux app as ChatWork's optional Linux command environment. Termux and its packages are downloaded separately; they are not bundled inside the ChatWork APK."))

        val statusCard = card()
        status = TextView(this).apply { textSize = 15f; setTextColor(ink); setLineSpacing(dp(3).toFloat(), 1f) }
        statusCard.addView(status)
        statusCard.addView(actionButton("Refresh connection status") { refreshStatus() })
        content.addView(statusCard)

        content.addView(title("1. Install Termux"))
        content.addView(hint("Install Termux from its official release source. Keep Termux and any Termux add-ons from the same distribution source to avoid signature conflicts."))
        content.addView(actionButton("Download official Termux") { openUrl("https://github.com/termux/termux-app/releases") })
        content.addView(actionButton("Open Termux", bottom = true) { openTermux() })

        content.addView(title("2. Enable ChatWork command access"))
        content.addView(hint("Two user-controlled permissions are required: enable allow-external-apps in Termux, and grant ChatWork the additional Android permission Run commands in Termux environment from ChatWork App info → Permissions → Additional permissions."))
        content.addView(actionButton("Grant ChatWork Termux command permission") { openChatWorkAppInfo() })
        content.addView(codeCard("mkdir -p ~/.termux && printf 'allow-external-apps = true\\n' >> ~/.termux/termux.properties"))
        content.addView(actionButton("Copy setup command") {
            copy("mkdir -p ~/.termux && printf 'allow-external-apps = true\\n' >> ~/.termux/termux.properties")
        })
        content.addView(actionButton("Test Termux connection", bottom = true) { runTermuxCommand("echo CHATWORK_TERMUX_CONNECTED") })

        content.addView(title("3. Install coding packages"))
        content.addView(hint("Choose only the tools you need. ChatWork requests installation through Termux; package installation requires your confirmation. Downloads use phone storage and data."))
        content.addView(actionButton("Install core tools · Python + Git") { confirmInstall(listOf("python", "git")) })
        content.addView(actionButton("Install web tools · Node.js") { confirmInstall(listOf("nodejs")) })
        content.addView(actionButton("Install native tools · Clang + CMake + Make") { confirmInstall(listOf("clang", "cmake", "make")) })
        content.addView(actionButton("Install Java / Gradle tools") { confirmInstall(listOf("openjdk-17", "gradle")) })
        content.addView(actionButton("Install all listed development tools", bottom = true) { confirmInstall(tools.map { it.id }) })

        val list = card()
        list.addView(label("Available packages", true))
        tools.forEach { tool ->
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(7), 0, dp(7)) }
            val info = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            info.addView(label(tool.label, true))
            info.addView(hint(tool.detail))
            row.addView(info, LinearLayout.LayoutParams(0, -2, 1f))
            row.addView(Button(this).apply { text = "Install"; isAllCaps = false; setOnClickListener { confirmInstall(listOf(tool.id)) } })
            list.addView(row)
        }
        content.addView(list)

        content.addView(title("4. Safety and limits"))
        content.addView(hint("JARVIS can request allow-listed package installs and run approved commands. Unknown shell scripts, destructive commands, root actions and access to private app data are not enabled by this setup. Review commands before approving them. Android battery and background limits still apply."))
        content.addView(actionButton("Back") { finish() })
        setContentView(root)
        refreshStatus()
    }

    private fun refreshStatus() {
        if (!::status.isInitialized) return
        val installed = isTermuxInstalled()
        val last = prefs.getString("last_result", "").orEmpty()
        val time = prefs.getLong("last_result_at", 0L)
        status.text = buildString {
            append(if (installed) "Termux app: Installed" else "Termux app: Not installed")
            append("\\nCommand bridge: ")
            append(if (!installed) "Unavailable until Termux is installed" else if (hasRunCommandPermission()) "Permission granted · external-command setting still needs test" else "Grant ChatWork the Termux command permission in App info")
            if (last.isNotBlank()) {
                append("\\nLast command result: "); append(last.take(700))
                if (time > 0L) append("\\nUpdated: ").append(java.text.DateFormat.getDateTimeInstance().format(java.util.Date(time)))
            }
        }
    }

    private fun hasRunCommandPermission(): Boolean = Build.VERSION.SDK_INT < 23 || checkSelfPermission("com.termux.permission.RUN_COMMAND") == PackageManager.PERMISSION_GRANTED

    private fun openChatWorkAppInfo() {
        runCatching { startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))) }
            .onFailure { Toast.makeText(this, "Open ChatWork App info and grant Run commands in Termux environment.", Toast.LENGTH_LONG).show() }
    }

    private fun isTermuxInstalled(): Boolean = try {
        @Suppress("DEPRECATION")
        packageManager.getPackageInfo("com.termux", 0)
        true
    } catch (_: PackageManager.NameNotFoundException) { false }

    private fun openTermux() {
        if (!isTermuxInstalled()) {
            Toast.makeText(this, "Install Termux first.", Toast.LENGTH_LONG).show()
            openUrl("https://github.com/termux/termux-app/releases")
            return
        }
        val launch = packageManager.getLaunchIntentForPackage("com.termux")
        if (launch != null) startActivity(launch) else Toast.makeText(this, "Termux launch screen not found.", Toast.LENGTH_LONG).show()
    }

    private fun confirmInstall(packages: List<String>) {
        if (!isTermuxInstalled()) {
            Toast.makeText(this, "Install Termux first.", Toast.LENGTH_LONG).show()
            return
        }
        val safe = packages.distinct().filter { id -> tools.any { it.id == id } }
        if (safe.isEmpty()) return
        AlertDialog.Builder(this)
            .setTitle("Install coding packages?")
            .setMessage("Termux will run:\\npkg update -y && pkg install -y ${safe.joinToString(" ")}\\n\\nThis downloads packages and uses phone storage/mobile data. Continue?")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Install") { _, _ -> runTermuxCommand("pkg update -y && pkg install -y ${safe.joinToString(" ")}") }
            .show()
    }

    private fun runTermuxCommand(command: String) {
        if (!isTermuxInstalled()) {
            Toast.makeText(this, "Install Termux first.", Toast.LENGTH_LONG).show()
            return
        }
        val resultIntent = Intent(this, JarvisTermuxResultReceiver::class.java).apply {
            action = JarvisTermuxResultReceiver.ACTION_RESULT
            data = Uri.parse("chatwork-termux://result/${System.currentTimeMillis()}")
        }
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_ONE_SHOT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
        val resultPendingIntent = PendingIntent.getBroadcast(this, (System.currentTimeMillis() and 0x7fffffff).toInt(), resultIntent, flags)
        val run = Intent("com.termux.RUN_COMMAND").apply {
            setClassName("com.termux", "com.termux.app.RunCommandService")
            putExtra("com.termux.RUN_COMMAND_PATH", "/data/data/com.termux/files/usr/bin/bash")
            putExtra("com.termux.RUN_COMMAND_ARGUMENTS", arrayOf("-lc", command + "; echo __CHATWORK_EXIT_CODE=$?"))
            putExtra("com.termux.RUN_COMMAND_WORKDIR", "/data/data/com.termux/files/home")
            putExtra("com.termux.RUN_COMMAND_BACKGROUND", true)
            putExtra("com.termux.RUN_COMMAND_PENDING_INTENT", resultPendingIntent)
        }
        try {
            startService(run)
            prefs.edit().putString("last_result", "Command submitted to Termux: ${command.take(180)}").putLong("last_result_at", System.currentTimeMillis()).apply()
            refreshStatus()
            Toast.makeText(this, "Command submitted to Termux.", Toast.LENGTH_LONG).show()
        } catch (e: SecurityException) {
            AlertDialog.Builder(this).setTitle("Termux command access is not enabled")
                .setMessage("Open Termux and ensure allow-external-apps = true is saved in ~/.termux/termux.properties. Then close and reopen Termux, and retry.\\n\\n${e.message.orEmpty()}")
                .setPositiveButton("Open Termux") { _, _ -> openTermux() }.setNegativeButton("Close", null).show()
        } catch (e: Exception) {
            Toast.makeText(this, "Could not start Termux: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    private fun openUrl(url: String) {
        runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
            .onFailure { Toast.makeText(this, "Could not open download page.", Toast.LENGTH_LONG).show() }
    }

    private fun copy(value: String) {
        val clipboard = getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
        clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Termux setup", value))
        Toast.makeText(this, "Command copied.", Toast.LENGTH_SHORT).show()
    }

    private fun card() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(14), dp(12), dp(14), dp(12))
        background = android.graphics.drawable.GradientDrawable().apply {
            setColor(surface); setStroke(dp(1), ChatWorkTheme.color(this@JarvisLinuxEnvironmentActivity, 0xFFE1E4E8.toInt()))
            cornerRadius = dp(16).toFloat()
        }
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) }
    }

    private fun codeCard(value: String): LinearLayout {
        val block = card()
        block.addView(TextView(this).apply { text = value; textSize = 12f; setTextColor(ink); setTextIsSelectable(true) })
        return block
    }

    private fun actionButton(textValue: String, bottom: Boolean = false, action: () -> Unit): Button =
        Button(this).apply {
            text = textValue; isAllCaps = false; setOnClickListener { action() }
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(if (bottom) 14 else 8) }
        }

    private fun title(value: String) = TextView(this).apply {
        text = value; textSize = 17f; setTextColor(ink); typeface = Typeface.DEFAULT_BOLD
        setPadding(0, dp(16), 0, dp(7))
    }

    private fun hint(value: String) = TextView(this).apply {
        text = value; textSize = 13f; setTextColor(muted); setLineSpacing(dp(2).toFloat(), 1f)
        setPadding(0, dp(3), 0, dp(8))
    }

    private fun label(value: String, strong: Boolean) = TextView(this).apply {
        text = value; textSize = 14f; setTextColor(ink)
        if (strong) typeface = Typeface.DEFAULT_BOLD
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
}

/** Stores the response delivered by Termux's RUN_COMMAND result PendingIntent. */
class JarvisTermuxResultReceiver : android.content.BroadcastReceiver() {
    override fun onReceive(context: android.content.Context, intent: Intent) {
        val resultBundle = intent.extras?.getBundle("result") ?: intent.extras
        val stdout = resultBundle?.getString("stdout").orEmpty()
        val stderr = resultBundle?.getString("stderr").orEmpty()
        val marker = Regex("__CHATWORK_EXIT_CODE=(\\d+)").find(stdout)
        val exitCode = marker?.groupValues?.getOrNull(1)?.toIntOrNull()
        val cleanOutput = stdout.replace(Regex("\\n?__CHATWORK_EXIT_CODE=\\d+\\s*$"), "").trim()
        val result = when {
            exitCode == 0 -> "Success (exit 0). " + cleanOutput.takeLast(500)
            exitCode != null -> "Failed (exit ${exitCode}). " + (stderr.ifBlank { cleanOutput }).takeLast(500)
            stderr.isNotBlank() -> "Termux command error: " + stderr.takeLast(500)
            else -> "Termux returned output, but no exit marker. " + cleanOutput.takeLast(500)
        }
        context.getSharedPreferences("jarvis_termux_bridge", android.content.Context.MODE_PRIVATE)
            .edit().putString("last_result", result).putLong("last_result_at", System.currentTimeMillis()).apply()
    }

    companion object { const val ACTION_RESULT = "com.worklyindia.chatwork.TERMUX_COMMAND_RESULT" }
}

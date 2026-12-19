package com.worklyindia.aivoice

import android.app.Activity
import android.app.AlertDialog
import android.Manifest
import android.content.pm.PackageManager
import android.content.Intent
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.WindowManager
import android.view.ViewGroup
import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.json.JSONArray
import com.google.firebase.messaging.FirebaseMessaging
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Mobile-friendly diagnostics and connection settings for ChatWork. */
class SettingsActivity : Activity() {
    private var dark = false
    private val bg get() = if (dark) 0xFF0E1013.toInt() else 0xFFF2F2EF.toInt()
    private val surface get() = if (dark) 0xFF171A1F.toInt() else 0xFFFFFFFF.toInt()
    private val primary get() = if (dark) 0xFFECEEF2.toInt() else 0xFF171816.toInt()
    private val secondary get() = if (dark) 0xFF9BA3AF.toInt() else 0xFF5F605A.toInt()
    private lateinit var content: LinearLayout
    private var pendingRelayEnable = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        dark = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        window.clearFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) window.setDecorFitsSystemWindows(true)
        window.statusBarColor = bg
        window.navigationBarColor = bg
        if (Build.VERSION.SDK_INT >= 29) {
            window.isNavigationBarContrastEnforced = false
            window.isStatusBarContrastEnforced = false
        }
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = if (dark) 0 else View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR

        val scroll = ScrollView(this).apply { setBackgroundColor(bg); clipToPadding = false }
        content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(10), dp(18), dp(28))
            setBackgroundColor(bg)
        }
        scroll.addView(content)
        setContentView(scroll)
        render()
    }

    override fun onResume() { super.onResume(); if (::content.isInitialized) render() }

    private fun render() {
        content.removeAllViews()
        content.addView(TextView(this).apply {
            text = "‹"; textSize = 30f; gravity = android.view.Gravity.CENTER; setTextColor(primary)
            contentDescription = "Back"
            background = GradientDrawable().apply {
                setColor(surface)
                setStroke(dp(1), if (dark) 0xFF2A2F37.toInt() else 0xFFE3E3DE.toInt())
                shape = GradientDrawable.OVAL
            }
            setOnClickListener { finish() }
        }, LinearLayout.LayoutParams(dp(44), dp(44)))
        content.addView(label("Settings", 30, primary, true))
        content.addView(label("ChatWork connection & diagnostics", 14, secondary, false))

        val fullScreenCard = card()
        fullScreenCard.addView(label("100% Battery Full-Screen Alert", 19, primary, true))
        val fullScreenAllowed = Build.VERSION.SDK_INT < 34 ||
            getSystemService(android.app.NotificationManager::class.java).canUseFullScreenIntent()
        fullScreenCard.addView(label(
            if (fullScreenAllowed) "✓ Full-screen alert access is available. ChatWork can request the 100% charging screen."
            else "⚠ Android is blocking full-screen launches. ChatWork will still show a normal 100% battery notification; tapping it opens the full-screen design.",
            14, if (fullScreenAllowed) 0xFF22A06B.toInt() else 0xFFD97706.toInt(), true
        ))
        fullScreenCard.addView(label(
            "If your phone provides the special access page, enable ChatWork there. Some Android / realme builds hide or restrict this setting; the app cannot bypass that system restriction.",
            12, secondary, false
        ))
        fullScreenCard.addView(Button(this).apply {
            text = "Open full-screen alert access"
            isAllCaps = false
            setOnClickListener { openFullScreenAlertAccess() }
        })
        content.addView(fullScreenCard)

        val prefs = getSharedPreferences(VoiceRelayService.STATUS_PREFS, MODE_PRIVATE)
        val tokenReady = !SecureDeviceTokenStore.read(this).isNullOrBlank()
        val relayEnabled = prefs.getBoolean(VoiceRelayService.RELAY_ENABLED_KEY, false)
        val status = prefs.getString(VoiceRelayService.STATUS_KEY, "Phone server has not reported a status yet.") ?: "Unknown"
        val heartbeat = prefs.getLong(VoiceRelayService.LAST_POLL_KEY, 0L)
        val online = relayEnabled && heartbeat > 0 && System.currentTimeMillis() - heartbeat < 60_000L && !status.contains("reconnect", true) && !status.contains("stopped", true)

        val relay = card()
        relay.addView(label("Website voice relay", 19, primary, true))
        relay.addView(label(
            if (relayEnabled) "ON · This phone can receive website AI / speech jobs while the foreground service notification is active."
            else "OFF · This phone is not polling for website jobs or processing website audio.",
            14, if (relayEnabled) 0xFF22A06B.toInt() else secondary, true
        ))
        relay.addView(label(
            "When enabled, Workly may send website-requested text or recorded audio to this phone. Speech is transcribed locally and the transcript is returned to Workly; generated speech is synthesized locally and uploaded. The relay does not record your microphone. Uses internet, battery and a visible foreground notification.",
            12, secondary, false
        ))
        relay.addView(Button(this).apply {
            text = if (relayEnabled) "Stop website voice relay" else "Review data use & enable relay"
            isAllCaps = false
            setOnClickListener {
                if (relayEnabled) disableWebsiteRelay() else requestWebsiteRelayEnable(tokenReady)
            }
        })

        val connection = card()
        connection.addView(label("Workly India account", 19, primary, true))
        connection.addView(label(if (tokenReady) "✓ Secure account registration active" else "⚠ Sign-in required", 15, if (tokenReady) 0xFF22A06B.toInt() else 0xFFD97706.toInt(), true))
        connection.addView(label(
            "Connection: " + if (!relayEnabled) "Relay off" else if (online) "Connected" else "Checking / reconnecting",
            16, if (!relayEnabled) secondary else if (online) 0xFF22A06B.toInt() else 0xFFD97706.toInt(), true
        ))
        connection.addView(label(status, 14, secondary, false))
        connection.addView(label("Last successful relay check: " + if (heartbeat > 0) time(heartbeat) + " (" + age(heartbeat) + ")" else "Not recorded yet", 13, secondary, false))
        connection.addView(label("Transport: outbound HTTPS · Relay: Supabase · Poll interval: 1 second", 12, secondary, false))
        connection.addView(label("Website relay is optional and OFF by default. Enable it above only if you want this phone to process website AI / speech jobs.", 13, secondary, false))
        connection.addView(Button(this).apply {
            text = "Refresh connection status"; isAllCaps = false; setOnClickListener { render() }
        })

        val diagnostics = card()
        diagnostics.addView(label("Connection checks", 19, primary, true))
        diagnostics.addView(checkLine("Workly account token", if (tokenReady) "Registered securely" else "Missing — sign in again", tokenReady))
        diagnostics.addView(checkLine("Phone relay service", if (!relayEnabled) "Off — not polling or processing jobs" else if (online) "Online / recent heartbeat" else "Enabled, but not confirmed online", !relayEnabled || online))
        diagnostics.addView(checkLine("Website requests", "Requests appear below when received by this phone", true))
        diagnostics.addView(checkLine("AI / speech processing", if (!relayEnabled) "Disabled until you enable the relay" else if (status.contains("failed", true) || status.contains("error", true)) status else "Ready when a website request arrives", !relayEnabled || (!status.contains("failed", true) && !status.contains("error", true))))
        diagnostics.addView(label("If a request fails, open its entry below for the recorded error message and time. Share that detail with support; never share account tokens.", 12, secondary, false))

        val history = card()
        history.addView(label("Recent activity · Last 1 hour", 19, primary, true))
        val events = readEvents().filter { System.currentTimeMillis() - it.optLong("at") <= 3_600_000L }.sortedByDescending { it.optLong("at") }
        history.addView(label(if (events.isEmpty()) "No website calls or errors recorded in the last hour." else "${events.size} activity records", 13, secondary, false))
        events.forEach { event ->
            val failed = event.optBoolean("error") || event.optString("message").contains("failed", true) || event.optString("message").contains("error", true)
            val item = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(10), dp(9), dp(10), dp(9))
                setBackgroundColor(if (failed) 0x22D97706 else bg)
            }
            item.addView(label((if (failed) "⚠ " else "• ") + event.optString("message"), 14, if (failed) 0xFFD97706.toInt() else primary, true))
            item.addView(label(time(event.optLong("at")) + "  ·  " + event.optString("kind", "Status"), 12, secondary, false))
            val detail = event.optString("detail")
            if (detail.isNotBlank()) item.addView(label(detail, 12, secondary, false))
            history.addView(item)
            history.addView(divider())
        }
        history.addView(Button(this).apply {
            text = "Refresh activity"; isAllCaps = false; setOnClickListener { render() }
        })
        history.addView(Button(this).apply {
            text = "Clear activity history"; isAllCaps = false; setOnClickListener {
                prefs.edit().remove(VoiceRelayService.EVENTS_KEY).apply(); render()
            }
        })
        content.addView(label("Privacy & reliability", 17, primary, true))
        content.addView(label("Website relay is OFF by default. When enabled, it receives website-requested text/audio jobs and returns local model results to Workly. You can stop it here at any time. A local activity history is kept for up to 24 hours; server-side relay history has a separate limited retention window.", 12, secondary, false))
        content.addView(Button(this).apply {
            text = "Open ChatWork Privacy Policy"
            isAllCaps = false
            setOnClickListener {
                runCatching { startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://worklyindia.devs.surf/chatwork-privacy.html"))) }
            }
        })
        content.addView(Button(this).apply {
            text = "Account & personal data deletion"
            isAllCaps = false
            setOnClickListener {
                runCatching { startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://worklyindia.devs.surf/data-deletion"))) }
            }
        })
        applyReferenceStyle(content)
    }


    private fun openFullScreenAlertAccess() {
        if (Build.VERSION.SDK_INT >= 34) {
            val fullScreenIntent = Intent(android.provider.Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT).apply {
                data = android.net.Uri.parse("package:$packageName")
            }
            try {
                startActivity(fullScreenIntent)
                return
            } catch (_: Exception) {
                // Some OEM builds do not expose this Android settings screen.
            }
        }
        val notificationIntent = Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
            putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, packageName)
        }
        try {
            startActivity(notificationIntent)
            android.widget.Toast.makeText(
                this,
                "This phone does not expose the full-screen access page. Check ChatWork notification settings; Android may still limit full-screen alerts.",
                android.widget.Toast.LENGTH_LONG
            ).show()
        } catch (_: Exception) {
            startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                android.net.Uri.parse("package:$packageName")))
        }
    }

    private fun applyReferenceStyle(parent: ViewGroup) {
        for (index in 0 until parent.childCount) {
            val child = parent.getChildAt(index)
            if (child is Button) {
                child.isAllCaps = false
                child.minHeight = dp(48)
                child.minWidth = 0
                child.setPadding(dp(16), dp(10), dp(16), dp(10))
                child.background = GradientDrawable().apply {
                    setColor(0xFFE4572E.toInt())
                    cornerRadius = dp(14).toFloat()
                }
                child.setTextColor(0xFFFFFFFF.toInt())
                child.backgroundTintList = ColorStateList.valueOf(0xFFE4572E.toInt())
            } else if (child is ViewGroup) {
                applyReferenceStyle(child)
            }
        }
    }

    private fun requestWebsiteRelayEnable(tokenReady: Boolean) {
        if (!tokenReady) {
            android.widget.Toast.makeText(this, "Sign in to your Workly India account before enabling the website relay.", android.widget.Toast.LENGTH_LONG).show()
            return
        }
        AlertDialog.Builder(this)
            .setTitle("Enable Website Voice Relay?")
            .setMessage(
                "When enabled, ChatWork keeps a visible foreground service running and checks Workly for jobs requested from your signed-in website session. The phone may download recorded audio for local speech-to-text and return the transcript to Workly. It may also receive text for local AI/translation and upload locally generated speech audio. This does not turn on your microphone or record ambient audio. Job text/audio is exchanged with Workly's Supabase relay, and internet data, battery and a foreground notification are required.\n\nYou can stop the relay here at any time. Keep it OFF if you do not want this phone to process website requests."
            )
            .setNegativeButton("Keep Off", null)
            .setPositiveButton("I understand — continue") { _, _ ->
                if (Build.VERSION.SDK_INT >= 33 &&
                    checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                ) {
                    pendingRelayEnable = true
                    requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQUEST_RELAY_NOTIFICATIONS)
                } else enableWebsiteRelay()
            }
            .show()
    }

    private fun enableWebsiteRelay() {
        if (SecureDeviceTokenStore.read(this).isNullOrBlank()) {
            android.widget.Toast.makeText(this, "Sign in to Workly India before enabling the relay.", android.widget.Toast.LENGTH_LONG).show()
            return
        }
        getSharedPreferences(VoiceRelayService.STATUS_PREFS, MODE_PRIVATE).edit()
            .putBoolean(VoiceRelayService.RELAY_ENABLED_KEY, true).apply()
        getSharedPreferences(VoiceWorkerCapabilityRegistry.WORKER_PREFS, MODE_PRIVATE).edit()
            .putBoolean(VoiceWorkerCapabilityRegistry.WORKER_ENABLED_KEY, true).apply()
        runCatching {
            val intent = Intent(this, VoiceRelayService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(intent) else startService(intent)
            val deviceToken = SecureDeviceTokenStore.read(this)
            if (!deviceToken.isNullOrBlank()) FirebaseMessaging.getInstance().token.addOnSuccessListener { fcmToken ->
                Thread { runCatching { VoiceRelayApi.registerFcmToken(deviceToken, fcmToken) } }.start()
            }
        }.onFailure {
            getSharedPreferences(VoiceRelayService.STATUS_PREFS, MODE_PRIVATE).edit()
                .putBoolean(VoiceRelayService.RELAY_ENABLED_KEY, false).apply()
            getSharedPreferences(VoiceWorkerCapabilityRegistry.WORKER_PREFS, MODE_PRIVATE).edit()
                .putBoolean(VoiceWorkerCapabilityRegistry.WORKER_ENABLED_KEY, false).apply()
            android.widget.Toast.makeText(this, "Could not start website relay: " + (it.message ?: "Android service error"), android.widget.Toast.LENGTH_LONG).show()
        }
        render()
    }

    private fun disableWebsiteRelay() {
        getSharedPreferences(VoiceRelayService.STATUS_PREFS, MODE_PRIVATE).edit()
            .putBoolean(VoiceRelayService.RELAY_ENABLED_KEY, false).apply()
        getSharedPreferences(VoiceWorkerCapabilityRegistry.WORKER_PREFS, MODE_PRIVATE).edit()
            .putBoolean(VoiceWorkerCapabilityRegistry.WORKER_ENABLED_KEY, false).apply()
        stopService(Intent(this, VoiceRelayService::class.java))
        val token = SecureDeviceTokenStore.read(this)
        if (!token.isNullOrBlank()) Thread({
            runCatching { VoiceRelayApi.setWorkerState(token, false, JSONArray()) }
            runCatching { VoiceRelayApi.unregisterFcmToken(token) }
        }, "ChatWork-relay-disable").start()
        android.widget.Toast.makeText(this, "Website voice relay stopped. No new website jobs will be processed.", android.widget.Toast.LENGTH_LONG).show()
        render()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQUEST_RELAY_NOTIFICATIONS) {
            val shouldEnable = pendingRelayEnable
            pendingRelayEnable = false
            if (shouldEnable && grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) {
                enableWebsiteRelay()
            } else if (shouldEnable) {
                android.widget.Toast.makeText(this, "Notification permission is required to show the relay's foreground-service status. Relay remains OFF.", android.widget.Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun readEvents(): List<JSONObject> {
        val raw = getSharedPreferences(VoiceRelayService.STATUS_PREFS, MODE_PRIVATE).getString(VoiceRelayService.EVENTS_KEY, "[]") ?: "[]"
        return runCatching {
            val array = JSONArray(raw)
            (0 until array.length()).mapNotNull { array.optJSONObject(it) }
        }.getOrDefault(emptyList())
    }

    private fun checkLine(name: String, value: String, ok: Boolean) = label((if (ok) "✓  " else "⚠  ") + name + ": " + value, 13, if (ok) 0xFF22A06B.toInt() else 0xFFD97706.toInt(), false)
    private fun card() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(16), dp(15), dp(16), dp(15))
        background = GradientDrawable().apply {
            setColor(surface)
            setStroke(dp(1), if (dark) 0xFF2A2F37.toInt() else 0xFFE3E3DE.toInt())
            cornerRadius = dp(18).toFloat()
        }
        elevation = 0f
        content.addView(this, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(14) })
    }
    private fun label(value: String, size: Int, color: Int, bold: Boolean) = TextView(this).apply {
        text = value; textSize = size.toFloat(); setTextColor(color)
        if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
        setPadding(0, dp(5), 0, dp(5))
    }
    private fun button(value: String, secondaryStyle: Boolean = false) = Button(this).apply {
        text = value; isAllCaps = false; minHeight = dp(48)
        setTextColor(if (secondaryStyle) primary else 0xFFFFFFFF.toInt())
    }
    private fun divider() = View(this).apply {
        setBackgroundColor(if (dark) 0x334B5B70 else 0x22304760)
        layoutParams = LinearLayout.LayoutParams(-1, dp(1))
    }
    private fun time(at: Long) = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(at))
    private fun age(at: Long): String {
        val seconds = ((System.currentTimeMillis() - at).coerceAtLeast(0) / 1000)
        return if (seconds < 60) "${seconds}s ago" else "${seconds / 60}m ago"
    }
    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    companion object { private const val REQUEST_RELAY_NOTIFICATIONS = 5201 }
}

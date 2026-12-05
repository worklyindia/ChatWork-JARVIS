package com.worklyindia.aivoice

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

/** User-visible controls limited to Android global navigation and scroll actions. */
class MobileControlActivity : Activity() {
    private lateinit var status: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // The standalone manual Mobile Control page is retired. Permission
        // management now lives in the unified System Permissions screen.
        startActivity(Intent(this, JarvisPermissionSetupActivity::class.java))
        finish()
        return
        if (!JarvisDistributionPolicy.allowsAccessibilityAutomation(BuildConfig.FLAVOR)) {
            setContentView(TextView(this).apply {
                text = "Full autonomous phone-screen control is disabled in the Play Store build. Android Accessibility automation is available only in the separately distributed Direct build after its in-app disclosure and your explicit permission."
                textSize = 16f
                setPadding(48, 48, 48, 48)
            })
            return
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(JarvisUiStyle.dp(this@MobileControlActivity, 20), JarvisUiStyle.dp(this@MobileControlActivity, 20), JarvisUiStyle.dp(this@MobileControlActivity, 20), JarvisUiStyle.dp(this@MobileControlActivity, 24))
        }
        root.addView(TextView(this).apply {
            text = "JARVIS Mobile Control"
            textSize = 24f
        })
        root.addView(TextView(this).apply {
            text = "Enable this service to let JARVIS open apps, find and tap visible controls, enter text in a focused field, and scroll. Screen content is inspected locally only when you give a command. You can turn this permission off anytime."
            setPadding(0, JarvisUiStyle.dp(this@MobileControlActivity, 16), 0, JarvisUiStyle.dp(this@MobileControlActivity, 16))
        })
        status = TextView(this).apply { setPadding(0, 8, 0, 16) }
        root.addView(status)
        button(root, "Enable / Review Accessibility permission") {
            JarvisAccessibilityDisclosure.show(this) {
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            }
        }
        button(root, "Back") { performGlobal(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK) }
        button(root, "Home") { performGlobal(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_HOME) }
        button(root, "Recent apps") { performGlobal(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_RECENTS) }
        button(root, "Scroll screen down") { scroll(true) }
        button(root, "Scroll screen up") { scroll(false) }
        button(root, "Scroll screen left") { horizontalScroll(false) }
        button(root, "Scroll screen right") { horizontalScroll(true) }
        button(root, "Read visible screen labels") { showVisibleScreen() }
        button(root, "Tap a visible button or link") { tapVisibleControl() }
        button(root, "Enter text in focused field") { enterTextInFocusedField() }
        button(root, "Wi-Fi settings") { openSetting(Settings.ACTION_WIFI_SETTINGS) }
        button(root, "Bluetooth settings") { openSetting(Settings.ACTION_BLUETOOTH_SETTINGS) }
        button(root, "Display settings") { openSetting(Settings.ACTION_DISPLAY_SETTINGS) }
        button(root, "Sound settings") { openSetting(Settings.ACTION_SOUND_SETTINGS) }
        button(root, "Location settings") { openSetting(Settings.ACTION_LOCATION_SOURCE_SETTINGS) }
        button(root, "Notification settings") { openSetting(Settings.ACTION_APP_NOTIFICATION_SETTINGS, Settings.EXTRA_APP_PACKAGE, packageName) }
        button(root, "Accessibility settings") {
            JarvisAccessibilityDisclosure.show(this) {
                openSetting(Settings.ACTION_ACCESSIBILITY_SETTINGS)
            }
        }
        button(root, "ChatWork app settings") {
            openSetting(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, data = android.net.Uri.parse("package:$packageName"))
        }
        button(root, "Launch an installed app") { showInstalledApps() }
        button(root, "Back to Assistant Tools") { finish() }
        setContentView(JarvisUiStyle.scrollView(this, root))
        refreshStatus()
    }

    override fun onResume() {
        super.onResume()
        if (::status.isInitialized) refreshStatus()
    }

    private fun button(root: LinearLayout, label: String, action: () -> Unit) {
        root.addView(JarvisUiStyle.styleButton(this, Button(this).apply {
            text = label
            setOnClickListener { action() }
        }), JarvisUiStyle.buttonParams(this))
        val help = mobileControlHelp(label)
        if (help.isNotBlank()) root.addView(TextView(this).apply {
            text = help
            textSize = 14f
            setLineSpacing(JarvisUiStyle.dp(this@MobileControlActivity, 2).toFloat(), 1f)
            setPadding(JarvisUiStyle.dp(this@MobileControlActivity, 12), 0, JarvisUiStyle.dp(this@MobileControlActivity, 12), JarvisUiStyle.dp(this@MobileControlActivity, 12))
        })
    }

    /** Explain each manual control in plain language, directly below its button. */
    private fun mobileControlHelp(label: String): String = when (label) {
        "Enable / Review Accessibility permission" -> "Required first step: Open Android Accessibility settings, find ChatWork or JARVIS Mobile Control under Installed/Downloaded apps, turn the service ON, review the system warning, and allow access. Return here and check that the status is connected."
        "Back" -> "Returns to the previous screen. Voice command: “Go back”."
        "Home" -> "Opens the phone Home screen. Voice command: “Open Home”."
        "Recent apps" -> "Opens the Recent apps overview so you can switch apps."
        "Scroll screen down" -> "Scrolls the current page down. Voice command: “Scroll down”."
        "Scroll screen up" -> "Scrolls the current page up. Voice command: “Scroll up”."
        "Scroll screen left" -> "Swipes a horizontal list or page to the left."
        "Scroll screen right" -> "Swipes a horizontal list or page to the right."
        "Read visible screen labels" -> "Reads accessibility labels from the foreground app. It cannot interpret video pixels or unlabeled images."
        "Tap a visible button or link" -> "Enter the exact label of a visible button or link. JARVIS will try to tap that visible control."
        "Enter text in focused field" -> "First focus a text field in the target app. Enter text here and JARVIS will type it into that focused field."
        "Wi-Fi settings" -> "Opens Android Wi-Fi settings. You choose and connect to the network."
        "Bluetooth settings" -> "Opens Bluetooth settings. You confirm device pairing."
        "Display settings" -> "Opens Android settings for brightness, display size, and screen options."
        "Sound settings" -> "Opens Android sound settings for ringtone, media, and notification volume."
        "Location settings" -> "Opens Android Location settings, where you manage the location toggle and app permissions."
        "Notification settings" -> "Opens ChatWork notification settings, where you manage notification categories and permissions."
        "Accessibility settings" -> "Returns to Android Accessibility settings, where you can review or turn the JARVIS service on or off."
        "ChatWork app settings" -> "Opens ChatWork App Info, including permissions, battery settings, and app details."
        "Launch an installed app" -> "Opens the installed apps list. Select an app to launch it."
        "Back to Assistant Tools" -> "Returns to the Assistant Tools page."
        else -> ""
    }

    private fun showInstalledApps() {
        val pm = packageManager
        val apps = pm.queryIntentActivities(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0
        ).sortedBy { it.loadLabel(pm).toString().lowercase() }
        if (apps.isEmpty()) {
            Toast.makeText(this, "No launchable apps found.", Toast.LENGTH_SHORT).show()
            return
        }
        val labels = apps.map { it.loadLabel(pm).toString() }.toTypedArray()
        AlertDialog.Builder(this).setTitle("Choose an app to open")
            .setItems(labels) { _, index ->
                val packageName = apps[index].activityInfo.packageName
                val launch = pm.getLaunchIntentForPackage(packageName)
                if (launch != null) {
                    try { startActivity(launch) }
                    catch (_: Exception) { Toast.makeText(this, "Unable to open this app.", Toast.LENGTH_SHORT).show() }
                }
            }.setNegativeButton("Cancel", null).show()
    }

    private fun openSetting(action: String, extraKey: String? = null, extraValue: String? = null, data: android.net.Uri? = null) {
        runCatching {
            val intent = Intent(action)
            if (extraKey != null && extraValue != null) intent.putExtra(extraKey, extraValue)
            if (data != null) intent.data = data
            startActivity(intent)
        }.onFailure {
            Toast.makeText(this, "Android could not open that Settings page.", Toast.LENGTH_LONG).show()
        }
    }

    private fun horizontalScroll(toRight: Boolean) {
        val service = MobileControlServiceRegistry.service
        if (service == null) {
            val message = when {
                !JarvisAccessibilityDisclosure.isAccepted(this) ->
                    "Open Enable / Review Accessibility permission, accept the in-app explanation, then enable ChatWork in Android Accessibility settings."
                !ChatWorkMobileControlService.enabled(this) ->
                    "Enable ChatWork JARVIS Mobile Control in Android Settings > Accessibility."
                else ->
                    "Accessibility is enabled but JARVIS is not connected. Turn ChatWork Mobile Control off and on in Accessibility settings, then return here."
            }
            Toast.makeText(this, message, Toast.LENGTH_LONG).show()
            return
        }
        val sent = if (toRight) service.swipeScreen(0.15f, 0.5f, 0.85f, 0.5f, 420L)
            else service.swipeScreen(0.85f, 0.5f, 0.15f, 0.5f, 420L)
        Toast.makeText(this, if (sent) "Horizontal scroll gesture sent." else "Gesture was blocked or unavailable on this screen.", Toast.LENGTH_SHORT).show()
    }

    private fun showVisibleScreen() {
        val service = MobileControlServiceRegistry.service
        if (service == null) {
            Toast.makeText(this, "Enable JARVIS Mobile Control in Accessibility settings first.", Toast.LENGTH_LONG).show()
            return
        }
        val progress = AlertDialog.Builder(this)
            .setTitle("Inspecting current screen")
            .setMessage("Reading visible labels and local screenshot OCR…")
            .setNegativeButton("Cancel", null)
            .create()
        progress.show()
        Thread({
            val snapshot = runCatching { service.describeActiveScreen(120) }.getOrElse { error ->
                "Could not inspect the active screen: " + (error.message ?: "accessibility read failed")
            }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                progress.dismiss()
                val body = JarvisUiStyle.styleBody(this, TextView(this).apply {
                    text = snapshot
                    setPadding(JarvisUiStyle.dp(this@MobileControlActivity, 20), JarvisUiStyle.dp(this@MobileControlActivity, 16), JarvisUiStyle.dp(this@MobileControlActivity, 20), JarvisUiStyle.dp(this@MobileControlActivity, 16))
                })
                AlertDialog.Builder(this).setTitle("Visible screen labels")
                    .setView(JarvisUiStyle.scrollView(this, LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; addView(body) }))
                    .setPositiveButton("Close", null).show()
            }
        }, "JARVIS-manual-screen-inspection").start()
    }
    private fun tapVisibleControl() {
        val input = EditText(this).apply { hint = "Exact visible button or link label" }
        AlertDialog.Builder(this).setTitle("Tap visible control").setView(input)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Tap") { _, _ ->
                val target = input.text.toString().trim()
                val sent = target.isNotBlank() &&
                    runCatching { MobileControlServiceRegistry.service?.clickVisibleText(target) == true }.getOrDefault(false)
                Toast.makeText(this, if (sent) "Tap action sent." else "Control not found, blocked, or Mobile Control is disabled.", Toast.LENGTH_LONG).show()
            }.show()
    }

    private fun enterTextInFocusedField() {
        val input = EditText(this).apply {
            hint = "Text to enter in the currently focused field"
            minLines = 2
            maxLines = 5
        }
        AlertDialog.Builder(this).setTitle("Enter text").setView(input)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Enter") { _, _ ->
                val value = input.text.toString()
                val sent = value.isNotBlank() &&
                    runCatching { MobileControlServiceRegistry.service?.setTextInFocusedField(value) == true }.getOrDefault(false)
                Toast.makeText(this, if (sent) "Text entry action sent." else "No safe focused text field was found.", Toast.LENGTH_LONG).show()
            }.show()
    }

    private fun refreshStatus() {
        status.text = if (ChatWorkMobileControlService.enabled(this) &&
            MobileControlServiceRegistry.service != null
        ) {
            "Accessibility control: enabled and connected"
        } else if (ChatWorkMobileControlService.enabled(this)) {
            "Accessibility permission is enabled. Waiting for Android to connect the service."
        } else if (!JarvisAccessibilityDisclosure.isAccepted(this)) {
            "Accessibility control: not ready. Tap Enable / Review Accessibility permission, accept the explanation, then enable ChatWork in Android Accessibility settings."
        } else {
            "Accessibility control: disabled. Enable ChatWork JARVIS Mobile Control in Android Settings > Accessibility."
        }
    }

    private fun performGlobal(action: Int) {
        val service = MobileControlServiceRegistry.service
        if (service == null || !service.performGlobalAction(action)) {
            Toast.makeText(this, "Enable JARVIS Mobile Control in Accessibility settings first.", Toast.LENGTH_LONG).show()
        }
        refreshStatus()
    }

    private fun scroll(forward: Boolean) {
        val service = MobileControlServiceRegistry.service
        if (service == null) {
            Toast.makeText(this, "Enable ChatWork Mobile Control in Accessibility settings first.", Toast.LENGTH_LONG).show()
        } else {
            val sent = runCatching { service.scrollCurrentScreen(forward) }.getOrDefault(false)
            Toast.makeText(this, if (sent) "Scroll action sent." else "No scrollable area found.", Toast.LENGTH_SHORT).show()
        }
        refreshStatus()
    }
}

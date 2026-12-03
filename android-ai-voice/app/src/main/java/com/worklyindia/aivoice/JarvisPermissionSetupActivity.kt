package com.worklyindia.aivoice

import android.app.Activity
import android.app.AlarmManager
import android.app.AppOpsManager
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.Settings
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

/** User-guided permission setup. Android/system/OEM restrictions are shown honestly; no access is granted silently. */
class JarvisPermissionSetupActivity : Activity() {
    private val dark get() = (resources.configuration.uiMode and 0x30) == 0x20
    private val ink get() = if (dark) 0xFFF2F5FA.toInt() else 0xFF142033.toInt()
    private val muted get() = if (dark) 0xFFB6C2D2.toInt() else 0xFF65748B.toInt()
    private val appUri get() = Uri.parse("package:$packageName")

    private val rows = listOf(
        Row(1, "Modify system settings", "OPTIONAL", "Only needed for supported controls such as changing screen brightness."),
        Row(2, "Device & app notifications", "OPTIONAL", "Lets JARVIS read notifications after you explicitly enable its notification access. Notifications may contain private information."),
        Row(3, "Usage access", "OPTIONAL", "Lets JARVIS identify which app is currently in use."),
        Row(4, "All files access", "RESTRICTED", "Broad storage access. Use only if file-management is a core feature; Google Play restricts eligibility."),
        Row(5, "Premium SMS access", "HIGH RISK / NOT REQUESTED", "This can send chargeable SMS and may increase your mobile bill. ChatWork does not request SEND_SMS because JARVIS does not need premium SMS for normal phone-control tasks. Android only lists apps that declare and qualify for SMS access."),
        Row(6, "Wi-Fi control", "LIMITED BY ANDROID", "The app-op can be user-controlled on supported devices, but Android 10+ blocks ordinary apps from directly turning Wi-Fi on/off. JARVIS can open the Internet panel and let you choose the network."),
        Row(7, "Media management apps", "RESTRICTED", "Broad media modification access. Prefer Android Photo Picker unless this special access is essential."),
        Row(8, "Display over other apps", "OPTIONAL", "Needed only for a floating JARVIS overlay."),
        Row(9, "Picture-in-picture (PIP)", "OPTIONAL", "Requires the activity to declare PiP support and Android to allow the app-op. JARVIS can use PiP only in supported screens."),
        Row(10, "Display pop-ups while in background", "DEVICE-DEPENDENT", "Realme/OEM-specific background pop-up setting; Android has no universal permission intent."),
        Row(11, "Send full-screen notifications", "LIMITED", "Android 14+ lets users allow full-screen intents for eligible alarm/call use cases."),
        Row(12, "Alarms & reminders", "OPTIONAL", "Needed only for precise scheduled reminders on Android 12+."),
        Row(13, "Turn screen on", "ANDROID 14+ / DEVICE-DEPENDENT", "Android 14+ exposes a TURN_SCREEN_ON permission/app-op for eligible use. It is not a normal runtime popup and some device policies may still block waking the display."),
        Row(14, "JARVIS Screen Reading & Control (Accessibility)", "REQUIRED FOR SCREEN CONTROL", "Required for JARVIS to read visible screen labels and support taps, typing and scrolling. Enable ChatWork Mobile Control in Android Accessibility settings. Screen content is read locally when a command needs it."),
        Row(15, "Phone state access (Away Mode)", "OPTIONAL", "Lets JARVIS detect that a cellular call is ringing while Away Mode is ON and alert you. It does not answer calls, record calls, or send messages to callers."),
        Row(16, "Default digital assistant app", "OPTIONAL · RECOMMENDED", "Choose ChatWork as Android default assistant. Android will ask you to confirm; Google Assistant can be selected again any time."),
        Row(17, "Access onscreen text & screenshots", "USER-CONTROLLED", "After ChatWork is selected as the default assistant, open Android Voice Input / Digital Assistant settings and enable Access onscreen text and Access screenshots if your device exposes these switches. Android controls these grants; ChatWork cannot switch them on silently.")
    ).filterNot { BuildConfig.FLAVOR.equals("playStore", ignoreCase = true) && it.number in setOf(4, 7, 14) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        render()
    }

    override fun onResume() {
        super.onResume()
        if (root != null) render()
    }

    private var root: LinearLayout? = null

    private fun render() {
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(24))
            setBackgroundColor(if (dark) 0xFF0B1220.toInt() else 0xFFF4F7FB.toInt())
        }
        root = page
        page.addView(TextView(this).apply {
            text = "‹   JARVIS System Permissions"
            textSize = 20f
            setTextColor(ink)
            setPadding(0, 0, 0, dp(12))
            setOnClickListener { finish() }
        })
        page.addView(TextView(this).apply {
            text = "Tap a row to open the closest Android setting. Some items are not grantable permissions; Android or Realme controls them. After returning, the status is checked again."
            textSize = 14f
            setLineSpacing(dp(2).toFloat(), 1f)
            setTextColor(muted)
            setPadding(0, 0, 0, dp(12))
        })

        val scroll = ScrollView(this).apply { isFillViewport = true; clipToPadding = false }
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        rows.forEach { row ->
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(12), dp(10), dp(12), dp(10))
                JarvisUiStyle.applyCardBackground(this@JarvisPermissionSetupActivity, this)
            }
            card.addView(TextView(this).apply {
                text = "${row.number}. ${row.name}  ·  ${row.classification}"
                textSize = 15f
                setTextColor(ink)
            })
            card.addView(TextView(this).apply {
                text = row.description
                textSize = 14f
                setLineSpacing(dp(2).toFloat(), 1f)
                setTextColor(muted)
                setPadding(0, dp(4), 0, dp(6))
            })
            card.addView(TextView(this).apply {
                text = statusText(row.number)
                textSize = 12f
                setTextColor(muted)
            })
            card.addView(JarvisUiStyle.styleButton(this, Button(this).apply {
                text = buttonLabel(row.number)
                setOnClickListener { openSettings(row.number) }
            }), JarvisUiStyle.buttonParams(this))
            list.addView(card, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })
        }
        scroll.addView(list)
        page.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        page.addView(JarvisUiStyle.styleButton(this, Button(this).apply {
            text = "Done"
            setOnClickListener { finish() }
        }), JarvisUiStyle.buttonParams(this))
        setContentView(page)
    }

    private fun buttonLabel(id: Int): String = when (id) {
        5, 6, 13 -> "Open app / special access settings"
        10 -> "Open ChatWork App Info"
        14 -> "Enable Accessibility Service"
        15 -> "Grant Phone permission"
        16 -> "Set ChatWork as default assistant"
        17 -> "Open assistant access settings"
        else -> "Open Android settings"
    }

    private fun statusText(id: Int): String = when (id) {
        1 -> if (Build.VERSION.SDK_INT >= 23 && Settings.System.canWrite(this)) "Status: Allowed" else "Status: Not allowed"
        2 -> {
            val component = ComponentName(this, JarvisNotificationListenerService::class.java)
            val granted = if (Build.VERSION.SDK_INT >= 27) {
                getSystemService(NotificationManager::class.java).isNotificationListenerAccessGranted(component)
            } else {
                Settings.Secure.getString(contentResolver, "enabled_notification_listeners").orEmpty().contains(component.flattenToString())
            }
            if (granted) "Status: Allowed" else "Status: Not allowed"
        }
        3 -> {
            val mode = getSystemService(AppOpsManager::class.java).checkOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS, android.os.Process.myUid(), packageName
            )
            if (mode == AppOpsManager.MODE_ALLOWED) "Status: Allowed" else "Status: Not allowed"
        }
        4 -> if (Build.VERSION.SDK_INT >= 30 && Environment.isExternalStorageManager()) "Status: Allowed" else "Status: Not allowed / unavailable on this Android version"
        5 -> if (packageManager.checkPermission("android.permission.SEND_SMS", packageName) == PackageManager.PERMISSION_GRANTED && appOpAllowed(AppOpsManager.OPSTR_SEND_SMS)) "Status: SMS send access allowed; premium SMS may still be carrier-controlled" else "Status: Not requested / not enabled; premium SMS is intentionally not used by JARVIS"
        6 -> if (appOpAllowed("android:change_wifi_state")) "Status: Wi-Fi control app-op allowed; direct toggle still blocked on Android 10+" else "Status: Wi-Fi control app-op not allowed / unsupported"
        7 -> if (Build.VERSION.SDK_INT >= 31 && android.provider.MediaStore.canManageMedia(this)) "Status: Allowed" else "Status: Not allowed / unavailable on this Android version"
        8 -> if (Build.VERSION.SDK_INT >= 23 && Settings.canDrawOverlays(this)) "Status: Allowed" else "Status: Not allowed"
        9 -> if (Build.VERSION.SDK_INT >= 26 && appOpAllowed("android:picture_in_picture")) "Status: Allowed by Android app-op" else "Status: Not allowed / PiP unavailable"
        10 -> "Status: Device/OEM-controlled; verify in the opened settings"
        13 -> if (Build.VERSION.SDK_INT >= 34 && packageManager.checkPermission("android.permission.TURN_SCREEN_ON", packageName) == PackageManager.PERMISSION_GRANTED && appOpAllowed("android:turn_screen_on")) "Status: Permission and app-op allowed" else if (Build.VERSION.SDK_INT >= 34) "Status: Not allowed / device policy may restrict it" else "Status: Android 14+ permission not available"
        14 -> when {
            !ChatWorkMobileControlService.enabled(this) -> "Status: Not enabled — screen reading/control unavailable"
            MobileControlServiceRegistry.service == null -> "Status: Enabled; waiting for Accessibility service connection"
            else -> "Status: Enabled and connected — JARVIS can read supported screen labels"
        }
        15 -> if (checkSelfPermission(android.Manifest.permission.READ_PHONE_STATE) == PackageManager.PERMISSION_GRANTED) "Status: Allowed" else "Status: Not allowed"
        16 -> if (Build.VERSION.SDK_INT >= 29 && getSystemService(android.app.role.RoleManager::class.java).isRoleHeld(android.app.role.RoleManager.ROLE_ASSISTANT)) "Status: ChatWork is the default assistant" else "Status: Another assistant is selected"
        17 -> if (Build.VERSION.SDK_INT >= 29 && getSystemService(android.app.role.RoleManager::class.java).isRoleHeld(android.app.role.RoleManager.ROLE_ASSISTANT)) "Status: Open Android settings to review text and screenshot access" else "Status: Select ChatWork as default assistant first"
        11 -> if (Build.VERSION.SDK_INT >= 34) {
            if (getSystemService(NotificationManager::class.java).canUseFullScreenIntent()) "Status: Allowed" else "Status: Not allowed"
        } else "Status: Android version does not expose this special-access switch"
        12 -> if (Build.VERSION.SDK_INT >= 31 && getSystemService(ALARM_SERVICE).let { (it as AlarmManager).canScheduleExactAlarms() }) "Status: Allowed" else "Status: Not allowed / not required on older Android"
        else -> "Status: Check Android settings"
    }

    private fun openSettings(id: Int) {
        if (id == 14) {
            JarvisAccessibilityDisclosure.show(this) { openSettingsInternal(id) }
            return
        }
        openSettingsInternal(id)
    }

    private fun openSettingsInternal(id: Int) {
        val appInfo = { Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, appUri) }
        val intent: Intent = when (id) {
            1 -> if (Build.VERSION.SDK_INT >= 23) Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, appUri) else appInfo()
            2 -> {
                if (Build.VERSION.SDK_INT >= 30) {
                    Intent("android.settings.NOTIFICATION_LISTENER_DETAIL_SETTINGS").putExtra(
                        "android.provider.extra.NOTIFICATION_LISTENER_COMPONENT_NAME",
                        ComponentName(this, JarvisNotificationListenerService::class.java).flattenToString()
                    )
                } else Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
            }
            3 -> Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)
            4 -> if (Build.VERSION.SDK_INT >= 30) Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, appUri) else appInfo()
            5 -> appInfo()
            6 -> appInfo()
            7 -> if (Build.VERSION.SDK_INT >= 31) Intent(Settings.ACTION_REQUEST_MANAGE_MEDIA, appUri) else appInfo()
            8 -> if (Build.VERSION.SDK_INT >= 23) Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, appUri) else appInfo()
            9 -> Intent("android.settings.PICTURE_IN_PICTURE_SETTINGS").setData(appUri)
            10, 13 -> appInfo()
            14 -> Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
            15 -> {
                if (checkSelfPermission(android.Manifest.permission.READ_PHONE_STATE) != PackageManager.PERMISSION_GRANTED) {
                    requestPermissions(arrayOf(android.Manifest.permission.READ_PHONE_STATE), 150)
                    return
                }
                appInfo()
            }
            16 -> {
                if (Build.VERSION.SDK_INT >= 29) {
                    val roles = getSystemService(android.app.role.RoleManager::class.java)
                    if (roles.isRoleAvailable(android.app.role.RoleManager.ROLE_ASSISTANT)) {
                        startActivityForResult(roles.createRequestRoleIntent(android.app.role.RoleManager.ROLE_ASSISTANT), 160)
                    } else {
                        Toast.makeText(this, "Android does not expose the assistant role on this device.", Toast.LENGTH_LONG).show()
                    }
                    return
                }
                Intent(Settings.ACTION_VOICE_INPUT_SETTINGS)
            }
            17 -> Intent(Settings.ACTION_VOICE_INPUT_SETTINGS)
            11 -> if (Build.VERSION.SDK_INT >= 34) Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, appUri) else appInfo()
            12 -> if (Build.VERSION.SDK_INT >= 31) Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, appUri) else appInfo()
            else -> appInfo()
        }

        val opened = tryOpen(intent)
        if (!opened && tryOpen(appInfo())) {
            Toast.makeText(this, "Opened ChatWork App Info. Find the matching permission under app settings if your phone provides it.", Toast.LENGTH_LONG).show()
        } else if (!opened) {
            Toast.makeText(this, "Android could not open this settings page on this device.", Toast.LENGTH_LONG).show()
        } else if (id == 5) {
            Toast.makeText(this, "Premium SMS can create carrier charges. ChatWork does not request SMS sending access; use Android Settings > Apps > Special app access > Premium SMS access only for an app that genuinely needs it.", Toast.LENGTH_LONG).show()
        } else if (id == 6) {
            Toast.makeText(this, "If your phone exposes Wi-Fi control access, find it under Settings > Apps > Special app access > Wi-Fi control > ChatWork. Android 10+ still blocks ordinary apps from directly switching Wi-Fi; JARVIS must use the Internet panel.", Toast.LENGTH_LONG).show()
        } else if (id == 13) {
            Toast.makeText(this, "Check Android Settings > Apps > Special app access > Turn screen on, if your device exposes this switch. It may be OEM-restricted.", Toast.LENGTH_LONG).show()
        } else if (id == 17) {
            Toast.makeText(this, "In Digital assistant app settings, enable Access onscreen text and Access screenshots if these options are shown. Return here to refresh the status.", Toast.LENGTH_LONG).show()
        }
    }

    private fun appOpAllowed(operation: String): Boolean = runCatching {
        val ops = getSystemService(AppOpsManager::class.java)
        val mode = ops.checkOpNoThrow(operation, android.os.Process.myUid(), packageName)
        mode == AppOpsManager.MODE_ALLOWED
    }.getOrDefault(false)

    private fun tryOpen(intent: Intent): Boolean = try {
        startActivity(intent)
        true
    } catch (_: Exception) {
        false
    }

    private data class Row(val number: Int, val name: String, val classification: String, val description: String)
    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
}

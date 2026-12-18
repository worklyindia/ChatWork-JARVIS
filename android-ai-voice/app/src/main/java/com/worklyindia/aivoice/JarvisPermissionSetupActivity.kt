package com.worklyindia.aivoice

import android.app.Activity
import android.app.AlertDialog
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
import android.os.Handler
import android.os.Looper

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
        Row(6, "Wi-Fi control", "LIMITED BY ANDROID", "The app-op can be user-controlled on supported devices, but Android 10+ blocks ordinary apps from directly turning Wi-Fi on/off. JARVIS can open the Internet panel and let you choose the network."),
        Row(7, "Media management apps", "RESTRICTED", "Broad media modification access. Prefer Android Photo Picker unless this special access is essential."),
        Row(8, "Display over other apps", "OPTIONAL", "Needed only for a floating JARVIS overlay."),
        Row(9, "Picture-in-picture (PIP)", "OPTIONAL", "Requires the activity to declare PiP support and Android to allow the app-op. JARVIS can use PiP only in supported screens."),
        Row(10, "Display pop-ups while in background", "DEVICE-DEPENDENT", "Opens Special app access; select Display pop-ups while in background, then ChatWork."),
        Row(11, "Send full-screen notifications", "LIMITED", "Android 14+ lets users allow full-screen intents for eligible alarm/call use cases."),
        Row(12, "Alarms & reminders", "OPTIONAL", "Needed only for precise scheduled reminders on Android 12+."),
        Row(13, "Turn screen on", "ANDROID 14+ / DEVICE-DEPENDENT", "Android 14+ exposes a TURN_SCREEN_ON permission/app-op for eligible use. It is not a normal runtime popup and some device policies may still block waking the display."),
        Row(14, "JARVIS Screen Reading & Control (Accessibility)", "REQUIRED FOR SCREEN CONTROL", "Required for JARVIS to read visible screen labels and support taps, typing and scrolling. Enable ChatWork Mobile Control in Android Accessibility settings. Screen content is read locally when a command needs it."),
        Row(15, "Phone state access (Away Mode)", "OPTIONAL", "Lets JARVIS detect that a cellular call is ringing while Away Mode is ON and alert you. It does not answer calls, record calls, or send messages to callers."),
        Row(16, "Default phone app", "USER-CONTROLLED", "Shows whether ChatWork is selected as the default dialer. Android asks you to confirm the change."),
        Row(17, "Default assistant screen access", "USER-CONTROLLED", "Manage on-screen text and screenshot access for ChatWork from Android Digital assistant settings. Set ChatWork as the default assistant there first."),
        Row(18, "Microphone", "REQUIRED FOR VOICE", "Allows JARVIS to hear your voice commands."),
        Row(19, "Camera", "OPTIONAL", "Allows the live self-camera preview during calls."),
        Row(20, "Physical activity", "OPTIONAL", "Allows JARVIS to read steps and activity data when supported."),
        Row(21, "Calendar", "OPTIONAL", "Allows JARVIS to read calendar events and help with schedules."),
        Row(22, "Call logs", "OPTIONAL", "Allows JARVIS to read recent call history, including caller and call time when Android grants access."),
        Row(23, "Contacts", "OPTIONAL", "Allows JARVIS to find people in your contacts when you ask it to."),
        Row(24, "Photos and videos", "OPTIONAL", "Allows JARVIS to access photos and videos you choose or grant access to."),
        Row(25, "Music and audio", "OPTIONAL", "Allows JARVIS to access audio files on your device."),
        Row(26, "Location", "OPTIONAL", "Allows location-aware commands when you grant approximate or precise location."),
        Row(27, "Notifications", "OPTIONAL", "Allows ChatWork to post JARVIS alerts and foreground-service notifications."),
        Row(28, "Access onscreen text", "ASSISTANT ACCESS", "Allow Android to share supported screen text with ChatWork when JARVIS is invoked."),
        Row(29, "Access screenshots", "ASSISTANT ACCESS", "Allow Android to share a screenshot with ChatWork when JARVIS is invoked."),
        Row(30, "Flash Screen", "ASSISTANT ACCESS", "Manage the Android visual disclosure effect when screen context is shared."),
        Row(31, "Diagnostics sharing", "OPTIONAL", "Share limited troubleshooting metadata only; never chat text, screenshots, audio or API keys."),
        Row(32, "Conversation memory", "LOCAL", "Keep recent conversation context on this phone."),
        Row(33, "Daily JARVIS briefing", "OPTIONAL", "Daily briefing and upcoming calendar alerts."),
        Row(34, "Proactive task follow-ups", "OPTIONAL", "Notifications for paused tasks; does not resume actions or start the microphone.")
    ).filterNot { BuildConfig.FLAVOR.equals("playStore", ignoreCase = true) && it.number in setOf(4, 7, 14) }

    private var root: LinearLayout? = null
    private val permissionSwitches = linkedMapOf<Int, TextView>()
    private val permissionHandler = Handler(Looper.getMainLooper())
    private val permissionMonitor = object : Runnable {
        override fun run() {
            refreshPermissionSwitches()
            permissionHandler.postDelayed(this, 2000L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        render()
    }

    override fun onResume() {
        super.onResume()
        refreshPermissionSwitches()
        permissionHandler.removeCallbacks(permissionMonitor)
        permissionHandler.post(permissionMonitor)
    }

    override fun onPause() {
        permissionHandler.removeCallbacks(permissionMonitor)
        super.onPause()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        refreshPermissionSwitches()
    }

    /** Re-check real Android grants while this screen is visible; never trust the switch's requested value. */
    private fun refreshPermissionSwitches() {
        permissionSwitches.forEach { (id, toggle) ->
            val actual = permissionEnabled(id)
            val label = permissionStateLabel(id, actual)
            if (toggle.text.toString() != label) {
                toggle.text = label
                toggle.setTextColor(if (label == "ON") (if (dark) 0xFF7DD3FC.toInt() else 0xFF1879B8.toInt()) else muted)
                toggle.contentDescription = rows.firstOrNull { it.number == id }?.name.orEmpty() + ", " + label
            }
        }
    }

    private fun render() {
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(8), 0, dp(16))
            setBackgroundColor(if (dark) 0xFF0E1013.toInt() else 0xFFF2F2EF.toInt())
        }
        root = page
        page.addView(TextView(this).apply {
            text = "‹   JARVIS System Permissions"
            textSize = 21f
            setTextColor(ink)
            setPadding(dp(20), dp(12), dp(20), dp(18))
            setOnClickListener { finish() }
        })
         val scroll = ScrollView(this).apply { isFillViewport = true; clipToPadding = false }
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        permissionSwitches.clear()
        rows.forEach { row ->
            val item = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
                setPadding(dp(20), dp(13), dp(18), dp(13))
                setBackgroundColor(if (dark) 0xFF171A1F.toInt() else 0xFFF8FAFC.toInt())
            }
            val labels = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = android.view.Gravity.CENTER_VERTICAL
            }
            labels.addView(TextView(this).apply {
                text = row.name
                textSize = 16f
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                setTextColor(ink)
            })
            labels.addView(TextView(this).apply {
                text = shortDescription(row.number, row.description)
                textSize = 13f
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                setTextColor(muted)
                setPadding(0, dp(3), 0, 0)
            })
            item.addView(labels, LinearLayout.LayoutParams(0, -2, 1f))
            val toggle = TextView(this).apply {
                text = permissionStateLabel(row.number, permissionEnabled(row.number))
                textSize = 13f
                typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
                gravity = android.view.Gravity.CENTER
                minWidth = dp(44)
                minHeight = dp(44)
                setPadding(dp(4), 0, dp(4), 0)
                setBackgroundColor(android.graphics.Color.TRANSPARENT)
                val enabled = permissionEnabled(row.number)
                setTextColor(if (permissionStateLabel(row.number, enabled) == "ON") (if (dark) 0xFF7DD3FC.toInt() else 0xFF1879B8.toInt()) else muted)
                contentDescription = row.name + ", " + permissionStateLabel(row.number, enabled)
                setOnClickListener { openPermissionControl(row.number, !permissionEnabled(row.number)) }
            }
            permissionSwitches[row.number] = toggle
            item.addView(toggle, LinearLayout.LayoutParams(-2, -2))
            item.setOnClickListener {
                if (row.number in 31..34) openPermissionControl(row.number, !permissionEnabled(row.number))
                else openSettings(row.number)
            }
            list.addView(item, LinearLayout.LayoutParams(-1, -2))
            list.addView(android.view.View(this).apply {
                setBackgroundColor(if (dark) 0xFF30343B.toInt() else 0xFFE1E6EC.toInt())
            }, LinearLayout.LayoutParams(-1, dp(1)))
        }
        scroll.addView(list)
        page.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        page.addView(JarvisUiStyle.styleButton(this, Button(this).apply {
            text = "Done"
            setOnClickListener { finish() }
        }), LinearLayout.LayoutParams(-1, dp(48)).apply {
            marginStart = dp(20); marginEnd = dp(20); topMargin = dp(12)
        })
        setContentView(page)
    }

    private fun shortDescription(id: Int, original: String): String = when (id) {
        1 -> "Change screen brightness and system settings"
        2 -> "Read notifications after you allow access"
        3 -> "See which app is currently in use"
        4 -> "Manage files across device storage"
        6 -> "Android limits direct Wi-Fi switching"
        7 -> "Manage media files when required"
        8 -> "Show JARVIS floating controls over apps"
        9 -> "Keep the call screen in a small floating window"
        10 -> "Allow background pop-ups; status may be OEM-restricted"
        11 -> "Show eligible urgent call notifications"
        12 -> "Schedule exact reminders"
        13 -> "Allow supported features to wake the display"
        14 -> "Read screen labels and perform supported actions"
        15 -> "Detect incoming cellular calls for Away Mode"
        16 -> "Check or choose ChatWork as the default phone app"
        17 -> "Manage assistant screen text and screenshots"
        18 -> "Hear your voice commands"
        19 -> "Show your live camera preview"
        20 -> "Read steps and physical activity"
        21 -> "Read calendar events"
        22 -> "Read recent call history"
        23 -> "Find people in your contacts"
        24 -> "Access photos and videos"
        25 -> "Access music and audio files"
        26 -> "Use approximate or precise location"
        27 -> "Show JARVIS notifications"
        28 -> "Share screen text; Android may hide the exact grant state"
        29 -> "Share screenshots; Android may hide the exact grant state"
        30 -> "System disclosure setting; status may not be readable"
        31 -> "Share limited diagnostics metadata"
        32 -> "Keep recent chat context locally"
        33 -> "Receive a daily JARVIS briefing"
        34 -> "Receive proactive task follow-ups"
        else -> original
    }

    private fun permissionStateLabel(id: Int, enabled: Boolean): String = when {
        id == 10 -> backgroundPopupState()
        id in 28..30 -> "CHECK"
        id == 4 && Build.VERSION.SDK_INT < 30 -> "N/A"
        id == 7 && Build.VERSION.SDK_INT < 31 -> "N/A"
        id == 9 && Build.VERSION.SDK_INT < 26 -> "N/A"
        id == 11 && Build.VERSION.SDK_INT < 34 -> "N/A"
        id == 12 && Build.VERSION.SDK_INT < 31 -> "N/A"
        id == 13 && Build.VERSION.SDK_INT < 34 -> "N/A"
        id == 16 && Build.VERSION.SDK_INT < 29 -> "N/A"
        id == 17 && Build.VERSION.SDK_INT < 29 -> "N/A"
        id == 20 && Build.VERSION.SDK_INT < 29 -> "N/A"
        else -> if (enabled) "ON" else "OFF"
    }

    private fun switchControllable(id: Int): Boolean = id != 10

    private fun permissionEnabled(id: Int): Boolean = when (id) {
        1 -> Build.VERSION.SDK_INT >= 23 && Settings.System.canWrite(this)
        2 -> {
            val component = ComponentName(this, JarvisNotificationListenerService::class.java)
            if (Build.VERSION.SDK_INT >= 27) getSystemService(NotificationManager::class.java).isNotificationListenerAccessGranted(component)
            else Settings.Secure.getString(contentResolver, "enabled_notification_listeners").orEmpty().contains(component.flattenToString())
        }
        3 -> getSystemService(AppOpsManager::class.java).checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, android.os.Process.myUid(), packageName) == AppOpsManager.MODE_ALLOWED
        4 -> Build.VERSION.SDK_INT >= 30 && Environment.isExternalStorageManager()
        6 -> appOpAllowed("android:change_wifi_state")
        7 -> Build.VERSION.SDK_INT >= 31 && android.provider.MediaStore.canManageMedia(this)
        8 -> Build.VERSION.SDK_INT >= 23 && Settings.canDrawOverlays(this)
        9 -> Build.VERSION.SDK_INT >= 26 && appOpAllowed("android:picture_in_picture")
        // ColorOS/realme background pop-up access has no public cross-OEM API.
        // Check the Android app-op when the OS exposes it; otherwise show CHECK.
        10 -> backgroundPopupState() == "ON"
        11 -> Build.VERSION.SDK_INT >= 34 && getSystemService(NotificationManager::class.java).canUseFullScreenIntent()
        12 -> Build.VERSION.SDK_INT >= 31 && (getSystemService(ALARM_SERVICE) as AlarmManager).canScheduleExactAlarms()
        13 -> Build.VERSION.SDK_INT >= 34 && permissionOrAppOpAllowed("android.permission.TURN_SCREEN_ON", "android:turn_screen_on")
        14 -> isMobileControlEnabled()
        15 -> checkSelfPermission(android.Manifest.permission.READ_PHONE_STATE) == PackageManager.PERMISSION_GRANTED
        16 -> Build.VERSION.SDK_INT >= 29 && getSystemService(android.app.role.RoleManager::class.java).isRoleHeld(android.app.role.RoleManager.ROLE_DIALER)
        17 -> isChatWorkDefaultAssistant()
        18 -> checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        19 -> checkSelfPermission(android.Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        20 -> Build.VERSION.SDK_INT >= 29 && checkSelfPermission("android.permission.ACTIVITY_RECOGNITION") == PackageManager.PERMISSION_GRANTED
        21 -> checkSelfPermission(android.Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED
        22 -> checkSelfPermission(android.Manifest.permission.READ_CALL_LOG) == PackageManager.PERMISSION_GRANTED
        23 -> checkSelfPermission(android.Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED
        24 -> if (Build.VERSION.SDK_INT >= 33) {
            checkSelfPermission("android.permission.READ_MEDIA_IMAGES") == PackageManager.PERMISSION_GRANTED ||
                checkSelfPermission("android.permission.READ_MEDIA_VIDEO") == PackageManager.PERMISSION_GRANTED ||
                (Build.VERSION.SDK_INT >= 34 && checkSelfPermission("android.permission.READ_MEDIA_VISUAL_USER_SELECTED") == PackageManager.PERMISSION_GRANTED)
        } else checkSelfPermission(android.Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
        25 -> if (Build.VERSION.SDK_INT >= 33) checkSelfPermission("android.permission.READ_MEDIA_AUDIO") == PackageManager.PERMISSION_GRANTED
              else checkSelfPermission(android.Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
        26 -> checkSelfPermission(android.Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
              checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        27 -> Build.VERSION.SDK_INT < 33 || checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        28 -> isAssistantScreenPermissionEnabled("assist_structure_enabled", "android:read_assist_structure")
        29 -> isAssistantScreenPermissionEnabled("assist_screenshot_enabled", "android:read_assist_screenshot")
        30 -> isAssistantDisclosureEnabled()
        31 -> JarvisPrivacyControls.isDiagnosticsSharingEnabled(this)
        32 -> JarvisConversationMemory.isEnabled(this)
        33 -> JarvisDailyAwareness.isEnabled(this)
        34 -> JarvisProactiveAwareness.isEnabled(this)
        else -> false
    }

    private fun buttonLabel(id: Int): String = when (id) {
        6, 10, 13 -> "Open Android settings"
        14 -> "Enable Accessibility Service"
        15 -> "Grant Phone permission"
        16 -> "Choose default phone app"
        17, 28, 29, 30 -> "Open digital assistant screen access settings"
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
        6 -> if (appOpAllowed("android:change_wifi_state")) "Status: Wi-Fi control app-op allowed; direct toggle still blocked on Android 10+" else "Status: Wi-Fi control app-op not allowed / unsupported"
        7 -> if (Build.VERSION.SDK_INT >= 31 && android.provider.MediaStore.canManageMedia(this)) "Status: Allowed" else "Status: Not allowed / unavailable on this Android version"
        8 -> if (Build.VERSION.SDK_INT >= 23 && Settings.canDrawOverlays(this)) "Status: Allowed" else "Status: Not allowed"
        9 -> if (Build.VERSION.SDK_INT >= 26 && appOpAllowed("android:picture_in_picture")) "Status: Allowed by Android app-op" else "Status: Not allowed / PiP unavailable"
        10 -> "Status: " + backgroundPopupState() + " — realme may restrict direct status access"
        13 -> if (Build.VERSION.SDK_INT >= 34 && permissionOrAppOpAllowed("android.permission.TURN_SCREEN_ON", "android:turn_screen_on")) "Status: Allowed" else if (Build.VERSION.SDK_INT >= 34) "Status: Off / device policy may restrict it" else "Status: Android 14+ permission not available"
        14 -> when {
            !isMobileControlEnabled() -> "Status: OFF — enable ChatWork Mobile Control in Accessibility settings"
            MobileControlServiceRegistry.service == null -> "Status: ON — service enabled; reconnecting or waiting for Android"
            else -> "Status: ON — service connected; JARVIS can use supported screen controls"
        }
        15 -> if (checkSelfPermission(android.Manifest.permission.READ_PHONE_STATE) == PackageManager.PERMISSION_GRANTED) "Status: Allowed" else "Status: Not allowed"
        16 -> if (permissionEnabled(16)) "Status: ChatWork is the default phone app" else "Status: Another app is the default phone app"
        20 -> if (Build.VERSION.SDK_INT >= 29 && checkSelfPermission("android.permission.ACTIVITY_RECOGNITION") == PackageManager.PERMISSION_GRANTED) "Status: Allowed" else "Status: Not allowed"
        21 -> if (checkSelfPermission(android.Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED) "Status: Allowed" else "Status: Not allowed"
        22 -> if (checkSelfPermission(android.Manifest.permission.READ_CALL_LOG) == PackageManager.PERMISSION_GRANTED) "Status: Allowed" else "Status: Not allowed"
        23 -> if (permissionEnabled(23)) "Status: Allowed" else "Status: Not allowed"
        24 -> if (permissionEnabled(24)) "Status: Allowed" else "Status: Not allowed"
        25 -> if (permissionEnabled(25)) "Status: Allowed" else "Status: Not allowed"
        26 -> if (permissionEnabled(26)) "Status: Allowed" else "Status: Not allowed"
        27 -> if (permissionEnabled(27)) "Status: Allowed" else "Status: Not allowed"
        28, 29, 30 -> if (!isChatWorkDefaultAssistant()) "Status: Choose ChatWork as the default digital assistant first" else "Status: CHECK — Android/OEM does not expose a reliable public grant query; invoke JARVIS and verify that Android supplies screen context."
        31 -> if (permissionEnabled(31)) "Status: ON" else "Status: OFF"
        32 -> if (permissionEnabled(32)) "Status: ON" else "Status: OFF"
        33 -> if (permissionEnabled(33)) "Status: ON" else "Status: OFF"
        34 -> if (permissionEnabled(34)) "Status: ON" else "Status: OFF"
        17 -> if (isChatWorkDefaultAssistant()) "Status: ChatWork is the default digital assistant" else "Status: Choose ChatWork as the default digital assistant"
        11 -> if (Build.VERSION.SDK_INT >= 34) {
            if (getSystemService(NotificationManager::class.java).canUseFullScreenIntent()) "Status: Allowed" else "Status: Not allowed"
        } else "Status: Android version does not expose this special-access switch"
        12 -> if (Build.VERSION.SDK_INT >= 31 && getSystemService(ALARM_SERVICE).let { (it as AlarmManager).canScheduleExactAlarms() }) "Status: Allowed" else "Status: Not allowed / not required on older Android"
        else -> "Status: Check Android settings"
    }

    private fun openPermissionControl(id: Int, requested: Boolean) {
        // Android owns special-access grants. Launch the relevant system page and
        // immediately restore the switch to the currently verified grant state.
        when (id) {
            20 -> if (requested && Build.VERSION.SDK_INT >= 29 && checkSelfPermission("android.permission.ACTIVITY_RECOGNITION") != PackageManager.PERMISSION_GRANTED) requestPermissions(arrayOf("android.permission.ACTIVITY_RECOGNITION"), 200)
            21 -> if (requested && checkSelfPermission(android.Manifest.permission.READ_CALENDAR) != PackageManager.PERMISSION_GRANTED) requestPermissions(arrayOf(android.Manifest.permission.READ_CALENDAR), 210)
            22 -> if (requested && checkSelfPermission(android.Manifest.permission.READ_CALL_LOG) != PackageManager.PERMISSION_GRANTED) requestPermissions(arrayOf(android.Manifest.permission.READ_CALL_LOG), 220)
            23 -> if (requested && !permissionEnabled(23)) requestPermissions(arrayOf(android.Manifest.permission.READ_CONTACTS), 230)
            24 -> if (requested && !permissionEnabled(24)) {
                val perms = if (Build.VERSION.SDK_INT >= 34) arrayOf("android.permission.READ_MEDIA_IMAGES", "android.permission.READ_MEDIA_VIDEO", "android.permission.READ_MEDIA_VISUAL_USER_SELECTED")
                    else if (Build.VERSION.SDK_INT >= 33) arrayOf("android.permission.READ_MEDIA_IMAGES", "android.permission.READ_MEDIA_VIDEO")
                    else arrayOf(android.Manifest.permission.READ_EXTERNAL_STORAGE)
                requestPermissions(perms, 240)
            }
            25 -> if (requested && !permissionEnabled(25)) {
                val perms = if (Build.VERSION.SDK_INT >= 33) arrayOf("android.permission.READ_MEDIA_AUDIO") else arrayOf(android.Manifest.permission.READ_EXTERNAL_STORAGE)
                requestPermissions(perms, 250)
            }
            26 -> if (requested && !permissionEnabled(26)) requestPermissions(arrayOf(android.Manifest.permission.ACCESS_COARSE_LOCATION, android.Manifest.permission.ACCESS_FINE_LOCATION), 260)
            27 -> if (requested && !permissionEnabled(27) && Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 270)
            28, 29, 30 -> openSettingsInternal(28)
            31 -> {
                if (requested) AlertDialog.Builder(this).setTitle("Enable diagnostics sharing?").setMessage("Only limited app/device version, provider/model, action type/status, error class and timing metadata may be shared. Chat text, AI replies, screen text, screenshots, microphone audio, notification contents, passwords and API keys are excluded.").setNegativeButton("Keep off", null).setPositiveButton("Enable") { _, _ -> JarvisPrivacyControls.setDiagnosticsSharingEnabled(this, true); refreshPermissionSwitches() }.show()
                else JarvisPrivacyControls.setDiagnosticsSharingEnabled(this, false)
            }
            32 -> {
                if (requested) JarvisConversationMemory.setEnabled(this, true)
                else AlertDialog.Builder(this).setTitle("Pause conversation memory?").setMessage("This clears recent chat history saved on this phone. Separately saved personal memories are not deleted.").setNegativeButton("Cancel", null).setPositiveButton("Pause and clear") { _, _ -> JarvisConversationMemory.setEnabled(this, false); refreshPermissionSwitches() }.show()
            }
            33 -> {
                JarvisDailyAwareness.setEnabled(this, requested)
                if (requested) JarvisBackgroundSupervisor.ensureScheduled(this)
            }
            34 -> {
                JarvisProactiveAwareness.setEnabled(this, requested)
                if (requested) JarvisBackgroundSupervisor.ensureScheduled(this)
            }
            18 -> {
                if (requested && checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                    requestPermissions(arrayOf(android.Manifest.permission.RECORD_AUDIO), 180)
                } else if (!requested) {
                    tryOpen(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, appUri))
                }
            }
            19 -> {
                if (requested && checkSelfPermission(android.Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
                    requestPermissions(arrayOf(android.Manifest.permission.CAMERA), 190)
                } else if (!requested) {
                    tryOpen(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, appUri))
                }
            }
            else -> openSettings(id)
        }
        permissionHandler.post { refreshPermissionSwitches() }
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
            6 -> Intent("android.settings.REQUEST_CHANGE_WIFI_STATE")
            7 -> if (Build.VERSION.SDK_INT >= 31) Intent(Settings.ACTION_REQUEST_MANAGE_MEDIA, appUri) else appInfo()
            8 -> if (Build.VERSION.SDK_INT >= 23) Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, appUri) else appInfo()
            9 -> Intent("android.settings.PICTURE_IN_PICTURE_SETTINGS").setData(appUri)
            10 -> openBackgroundPopupSettings()
            13 -> Intent("android.settings.TURN_SCREEN_ON_SETTINGS", appUri)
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
                    val roleManager = getSystemService(android.app.role.RoleManager::class.java)
                    if (!roleManager.isRoleHeld(android.app.role.RoleManager.ROLE_DIALER)) {
                        if (tryOpen(roleManager.createRequestRoleIntent(android.app.role.RoleManager.ROLE_DIALER))) return
                    }
                }
                tryOpen(Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS))
                return
            }
            17 -> {
                if (Build.VERSION.SDK_INT >= 29) {
                    val roleManager = getSystemService(android.app.role.RoleManager::class.java)
                    if (!isChatWorkDefaultAssistant()) {
                        val roleIntent = roleManager.createRequestRoleIntent(android.app.role.RoleManager.ROLE_ASSISTANT)
                        if (tryOpen(roleIntent)) return
                    }
                }
                Intent(Settings.ACTION_VOICE_INPUT_SETTINGS)
            }
            28, 29, 30 -> Intent(Settings.ACTION_VOICE_INPUT_SETTINGS)
            18, 19, 20, 21, 22, 23, 24, 25, 26, 27 -> {
                val permissionRequest = when (id) {
                    18 -> arrayOf(android.Manifest.permission.RECORD_AUDIO)
                    19 -> arrayOf(android.Manifest.permission.CAMERA)
                    20 -> if (Build.VERSION.SDK_INT >= 29) arrayOf("android.permission.ACTIVITY_RECOGNITION") else emptyArray()
                    21 -> arrayOf(android.Manifest.permission.READ_CALENDAR)
                    22 -> arrayOf(android.Manifest.permission.READ_CALL_LOG)
                    23 -> arrayOf(android.Manifest.permission.READ_CONTACTS)
                    24 -> if (Build.VERSION.SDK_INT >= 34) arrayOf("android.permission.READ_MEDIA_IMAGES", "android.permission.READ_MEDIA_VIDEO", "android.permission.READ_MEDIA_VISUAL_USER_SELECTED") else if (Build.VERSION.SDK_INT >= 33) arrayOf("android.permission.READ_MEDIA_IMAGES", "android.permission.READ_MEDIA_VIDEO") else arrayOf(android.Manifest.permission.READ_EXTERNAL_STORAGE)
                    25 -> if (Build.VERSION.SDK_INT >= 33) arrayOf("android.permission.READ_MEDIA_AUDIO") else arrayOf(android.Manifest.permission.READ_EXTERNAL_STORAGE)
                    26 -> arrayOf(android.Manifest.permission.ACCESS_COARSE_LOCATION, android.Manifest.permission.ACCESS_FINE_LOCATION)
                    else -> if (Build.VERSION.SDK_INT >= 33) arrayOf(android.Manifest.permission.POST_NOTIFICATIONS) else emptyArray()
                }
                if (permissionRequest.isNotEmpty()) requestPermissions(permissionRequest, 270 + id)
                else Toast.makeText(this, "This permission is not required on this Android version.", Toast.LENGTH_SHORT).show()
                return
            }
            11 -> if (Build.VERSION.SDK_INT >= 34) Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, appUri) else appInfo()
            12 -> if (Build.VERSION.SDK_INT >= 31) Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, appUri) else appInfo()
            else -> appInfo()
        }

        val opened = tryOpen(intent)
        if (!opened && id == 6) {
            if (tryOpen(Intent("android.settings.SPECIAL_ACCESS_SETTINGS"))) return
            if (tryOpen(Intent(Settings.ACTION_SETTINGS))) return
        } else if (!opened && id == 10) {
            if (tryOpen(Intent(Settings.ACTION_SETTINGS))) return
        } else if (!opened && id == 13) {
            if (tryOpen(Intent("android.settings.SPECIAL_ACCESS_SETTINGS"))) return
            if (tryOpen(Intent(Settings.ACTION_SETTINGS))) return
        }
        if (!opened && tryOpen(appInfo())) {
            Toast.makeText(this, "Opened ChatWork App Info. Find the matching permission under app settings if your phone provides it.", Toast.LENGTH_LONG).show()
        } else if (!opened) {
            Toast.makeText(this, "Android could not open this settings page on this device.", Toast.LENGTH_LONG).show()
        } else if (id == 10) {
            Toast.makeText(this, "Open Apps > Special app access > Display pop-ups while in background > ChatWork.", Toast.LENGTH_LONG).show()
        } else if (id == 6) {
            // The destination is now visible; do not replace it with a toast-only instruction.
        } else if (id == 13) {
            Toast.makeText(this, "Check Android Settings > Apps > Special app access > Turn screen on, if your device exposes this switch. It may be OEM-restricted.", Toast.LENGTH_LONG).show()
        } else if (id == 17) {
            Toast.makeText(this, "Choose ChatWork in Digital assistant app, then enable Access onscreen text and Access screenshots.", Toast.LENGTH_LONG).show()
        }
    }

    /** Android/OEM builds expose assistant selection through either ROLE_ASSISTANT or VoiceInteractionService. */
    private fun isChatWorkDefaultAssistant(): Boolean {
        if (Build.VERSION.SDK_INT < 23) return false
        val roleHeld = runCatching {
            Build.VERSION.SDK_INT >= 29 &&
                getSystemService(android.app.role.RoleManager::class.java)
                    .isRoleHeld(android.app.role.RoleManager.ROLE_ASSISTANT)
        }.getOrDefault(false)
        val configuredService = runCatching {
            Settings.Secure.getString(contentResolver, "voice_interaction_service").orEmpty()
        }.getOrDefault("")
        return roleHeld || configuredService.substringBefore("/").contains(packageName)
    }

    /** Android exposes assistant grants through secure toggles on some OEM builds and app-ops on others. */
    private fun isAssistantScreenPermissionEnabled(secureKey: String, appOp: String): Boolean {
        if (Build.VERSION.SDK_INT < 29 || !isChatWorkDefaultAssistant()) return false
        val secureEnabled = runCatching {
            Settings.Secure.getInt(contentResolver, secureKey, 0) == 1
        }.getOrDefault(false)
        val appOpEnabled = runCatching {
            getSystemService(AppOpsManager::class.java).checkOpNoThrow(
                appOp, android.os.Process.myUid(), packageName
            ) == AppOpsManager.MODE_ALLOWED
        }.getOrDefault(false)
        return secureEnabled || appOpEnabled
    }

    /** Flash Screen is the system's assistant disclosure preference, separate from text/screenshot access. */
    private fun isAssistantDisclosureEnabled(): Boolean {
        if (Build.VERSION.SDK_INT < 29 || !isChatWorkDefaultAssistant()) return false
        return runCatching {
            Settings.Secure.getInt(contentResolver, "assist_disclosure_enabled", 1) == 1
        }.getOrDefault(false)
    }

    /** OPPO/realme expose this special access through a vendor settings page; Android has no public status API. */
    private fun backgroundPopupState(): String {
        val mode = runCatching {
            getSystemService(AppOpsManager::class.java).checkOpNoThrow(
                "android:background_activity_starts", android.os.Process.myUid(), packageName
            )
        }.getOrNull()
        // A default/unavailable app-op is not proof of denial or approval. ColorOS
        // may keep the authoritative background-popup toggle outside public APIs.
        return when (mode) {
            AppOpsManager.MODE_ALLOWED -> "ON"
            AppOpsManager.MODE_IGNORED, AppOpsManager.MODE_ERRORED -> "OFF"
            else -> "CHECK"
        }
    }

    private fun openBackgroundPopupSettings(): Intent {
        val vendor = Intent("com.coloros.safecenter.permission.PermissionManagerActivity").apply {
            putExtra("packageName", packageName)
            putExtra("pkgName", packageName)
            putExtra(Intent.EXTRA_PACKAGE_NAME, packageName)
        }
        if (vendor.resolveActivity(packageManager) != null) return vendor
        return Intent("android.settings.SPECIAL_ACCESS_SETTINGS").apply {
            putExtra(Intent.EXTRA_PACKAGE_NAME, packageName)
            putExtra("android.provider.extra.APP_PACKAGE", packageName)
        }
    }

    private fun isMobileControlEnabled(): Boolean {
        val component = ComponentName(this, ChatWorkMobileControlService::class.java)
        val manager = getSystemService(android.view.accessibility.AccessibilityManager::class.java)
        return runCatching {
            manager.getEnabledAccessibilityServiceList(android.accessibilityservice.AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
                .any { info ->
                    val service = info.resolveInfo.serviceInfo
                    ComponentName(service.packageName, service.name) == component
                }
        }.getOrDefault(false)
    }

    private fun permissionOrAppOpAllowed(permission: String, operation: String): Boolean = runCatching {
        val ops = getSystemService(AppOpsManager::class.java)
        when (ops.checkOpNoThrow(operation, android.os.Process.myUid(), packageName)) {
            AppOpsManager.MODE_ALLOWED -> true
            AppOpsManager.MODE_DEFAULT -> packageManager.checkPermission(permission, packageName) == PackageManager.PERMISSION_GRANTED
            else -> false
        }
    }.getOrDefault(false)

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

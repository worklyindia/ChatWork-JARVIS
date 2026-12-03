package com.worklyindia.aivoice

import android.app.ActivityManager
import android.app.AlarmManager
import android.app.AppOpsManager
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.PermissionInfo
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.Environment
import android.os.PowerManager
import android.os.StatFs
import android.provider.Settings
import java.util.Locale

/**
 * Live, read-only self-awareness for JARVIS. Reports declared Android permissions,
 * special access, device state and honest action boundaries. Never grants access.
 */
object JarvisMobileCapabilitySnapshot {
    data class PermissionState(
        val name: String,
        val granted: Boolean,
        val explanation: String
    )

    private val explanations = mapOf(
        "android.permission.RECORD_AUDIO" to "Microphone input and wake-word/voice capture while Android allows the foreground microphone service.",
        "android.permission.CAMERA" to "Camera capture or visual input in supported ChatWork features.",
        "android.permission.READ_PHONE_STATE" to "Limited phone-state detection for the optional Away Mode feature.",
        "android.permission.READ_CALENDAR" to "Read calendar events in supported calendar features.",
        "android.permission.WRITE_CALENDAR" to "Create or edit calendar events if this permission is declared and granted.",
        "android.permission.POST_NOTIFICATIONS" to "Show JARVIS foreground-service, reminder and task notifications on Android 13+.",
        "android.permission.ACCESS_FINE_LOCATION" to "Precise location in features that explicitly request it.",
        "android.permission.ACCESS_COARSE_LOCATION" to "Approximate location in features that explicitly request it.",
        "android.permission.READ_CONTACTS" to "Read contacts only in a feature that explicitly needs it.",
        "android.permission.SEND_SMS" to "Send SMS; this is not required for normal JARVIS control and is not enabled by default.",
        "android.permission.READ_SMS" to "Read SMS; not required for normal JARVIS control.",
        "android.permission.READ_EXTERNAL_STORAGE" to "Legacy shared-storage read access on older Android versions.",
        "android.permission.WRITE_EXTERNAL_STORAGE" to "Legacy shared-storage write access on older Android versions."
    )

    fun declaredRuntimePermissions(context: Context): List<PermissionState> = runCatching {
        @Suppress("DEPRECATION")
        val info = context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_PERMISSIONS)
        info.requestedPermissions.orEmpty().mapNotNull { permission ->
            val permissionInfo = runCatching {
                context.packageManager.getPermissionInfo(permission, 0)
            }.getOrNull() ?: return@mapNotNull null
            val protection = permissionInfo.protectionLevel and PermissionInfo.PROTECTION_MASK_BASE
            if (protection != PermissionInfo.PROTECTION_DANGEROUS) return@mapNotNull null
            val granted = runCatching {
                context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
            }.getOrDefault(false)
            PermissionState(permission, granted, explanations[permission] ?: "Android runtime permission used only by its matching supported feature.")
        }
    }.getOrDefault(emptyList())

    private fun notificationListenerGranted(context: Context): Boolean = runCatching {
        val component = ComponentName(context, JarvisNotificationListenerService::class.java)
        if (Build.VERSION.SDK_INT >= 27) context.getSystemService(NotificationManager::class.java)
            .isNotificationListenerAccessGranted(component)
        else Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners")
            .orEmpty().contains(component.flattenToString())
    }.getOrDefault(false)

    private fun usageAccessGranted(context: Context): Boolean = runCatching {
        val ops = context.getSystemService(AppOpsManager::class.java)
        ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, android.os.Process.myUid(), context.packageName) == AppOpsManager.MODE_ALLOWED
    }.getOrDefault(false)

    private fun writeSettingsGranted(context: Context): Boolean =
        Build.VERSION.SDK_INT >= 23 && runCatching { Settings.System.canWrite(context) }.getOrDefault(false)

    private fun allFilesGranted(): Boolean =
        Build.VERSION.SDK_INT >= 30 && runCatching { Environment.isExternalStorageManager() }.getOrDefault(false)

    fun read(context: Context): String {
        fun granted(permission: String): Boolean =
            runCatching { context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED }
                .getOrDefault(false)

        val accessibilityEnabled = runCatching { ChatWorkMobileControlService.enabled(context) }.getOrDefault(false)
        val accessibilityConnected = MobileControlServiceRegistry.service != null
        val notifications = runCatching { context.getSystemService(NotificationManager::class.java).areNotificationsEnabled() }.getOrDefault(false)
        val notificationListener = notificationListenerGranted(context)
        val usageAccess = usageAccessGranted(context)
        val batteryOptimized = runCatching {
            val power = context.getSystemService(Context.POWER_SERVICE) as PowerManager
            power.isIgnoringBatteryOptimizations(context.packageName).not()
        }.getOrDefault(true)
        val exactAlarms = if (Build.VERSION.SDK_INT >= 31) runCatching {
            context.getSystemService(AlarmManager::class.java).canScheduleExactAlarms()
        }.getOrDefault(false) else true
        val overlay = if (Build.VERSION.SDK_INT >= 23) runCatching { Settings.canDrawOverlays(context) }.getOrDefault(false) else false
        val writeSettings = writeSettingsGranted(context)
        val allFiles = allFilesGranted()
        val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val audioLevels = listOf(
            "media" to AudioManager.STREAM_MUSIC,
            "ring" to AudioManager.STREAM_RING,
            "alarm" to AudioManager.STREAM_ALARM,
            "notification" to AudioManager.STREAM_NOTIFICATION,
            "system" to AudioManager.STREAM_SYSTEM
        ).joinToString("; ") { (label, stream) ->
            val max = runCatching { audio.getStreamMaxVolume(stream) }.getOrDefault(0)
            val current = runCatching { audio.getStreamVolume(stream) }.getOrDefault(0)
            "$label ${if (max > 0) current * 100 / max else 0}%"
        }
        val brightness = runCatching {
            val current = Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS, -1)
            if (current >= 0) "${current * 100 / 255}% (system brightness)" else "not exposed"
        }.getOrDefault("not exposed")
        val network = runCatching {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            val caps = cm.activeNetwork?.let(cm::getNetworkCapabilities)
            when {
                caps == null -> "offline / unknown"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "mobile data"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "Ethernet"
                else -> "connected"
            }
        }.getOrDefault("unknown")
        val launchableApps = runCatching {
            context.packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
                .count { it.activityInfo?.packageName != context.packageName }
        }.getOrDefault(0)
        val runtimePermissions = declaredRuntimePermissions(context)
        val activityManager = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val memoryInfo = ActivityManager.MemoryInfo().also { activityManager.getMemoryInfo(it) }
        val storageInfo = runCatching { StatFs(Environment.getDataDirectory().absolutePath) }.getOrNull()
        val storageTotal = storageInfo?.totalBytes ?: 0L
        val storageAvailable = storageInfo?.availableBytes ?: 0L
        val batteryPercent = runCatching {
            val intent = context.registerReceiver(null, android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val level = intent?.getIntExtra("level", -1) ?: -1
            val scale = intent?.getIntExtra("scale", -1) ?: -1
            if (level >= 0 && scale > 0) (level * 100) / scale else null
        }.getOrNull()
        val display = context.resources.displayMetrics
        val installedAppLabels = runCatching {
            context.packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
                .mapNotNull { it.loadLabel(context.packageManager)?.toString()?.takeIf { label -> label.isNotBlank() } }
                .distinct().sortedBy { it.lowercase(Locale.ROOT) }.take(100)
        }.getOrDefault(emptyList())
        val thermalStatus = if (Build.VERSION.SDK_INT >= 29) runCatching {
            when ((context.getSystemService(Context.POWER_SERVICE) as PowerManager).currentThermalStatus) { 0 -> "NONE"; 1 -> "LIGHT"; 2 -> "MODERATE"; 3 -> "SEVERE"; 4 -> "CRITICAL"; 5 -> "EMERGENCY"; 6 -> "SHUTDOWN"; else -> "UNKNOWN" }
        }.getOrDefault("UNKNOWN") else "NOT EXPOSED BY ANDROID VERSION"
        val lines = runtimePermissions.map { state ->
            val short = state.name.substringAfterLast('.')
            "- $short: ${if (state.granted) "GRANTED" else "NOT GRANTED"} — ${state.explanation}"
        }

        return buildString {
            appendLine("JARVIS SELF-AWARENESS / ANDROID DEVICE CAPABILITY REPORT")
            appendLine("Sampled live at: ${java.text.DateFormat.getDateTimeInstance().format(java.util.Date())}")
            appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL}; Android ${Build.VERSION.RELEASE} / API ${Build.VERSION.SDK_INT}; security patch: ${Build.VERSION.SECURITY_PATCH}")
            appendLine("Hardware: ${Runtime.getRuntime().availableProcessors()} logical CPU cores; ABIs: ${Build.SUPPORTED_ABIS.joinToString()}; RAM: ${memoryInfo.totalMem / (1024 * 1024)} MB total, ${memoryInfo.availMem / (1024 * 1024)} MB available; low-memory: ${memoryInfo.lowMemory}; thermal: $thermalStatus.")
            appendLine("Internal storage: ${storageTotal / (1024L * 1024L * 1024L)} GB total, ${storageAvailable / (1024L * 1024L * 1024L)} GB available.")
            appendLine("Display: ${display.widthPixels}x${display.heightPixels}px; density ${display.density}; ${display.densityDpi} dpi.")
            appendLine("Battery: ${batteryPercent?.let { "$it%" } ?: "not exposed"}; battery optimization active: $batteryOptimized.")
            appendLine("Current audio levels: $audioLevels.")
            appendLine("Current display brightness: $brightness.")
            appendLine("Network: $network; visible launchable apps: $launchableApps (Android package visibility may limit this count).")
            appendLine("Launchable app names visible to JARVIS (up to 100): ${installedAppLabels.joinToString(", ").ifBlank { "none exposed" }}")
            appendLine()
            appendLine("USER-GRANTED RUNTIME PERMISSIONS (manifest-declared dangerous permissions only):")
            if (lines.isEmpty()) appendLine("- No runtime dangerous permissions detected.")
            else lines.forEach { appendLine(it) }
            appendLine()
            appendLine("SPECIAL ACCESS / SERVICE STATUS:")
            appendLine("- Accessibility screen control: ${if (accessibilityEnabled && accessibilityConnected) "READY (enabled and connected)" else if (accessibilityEnabled) "ENABLED BUT NOT CONNECTED" else "NOT ENABLED"}. Required for supported screen reading, tapping, typing and scrolling.")
            appendLine("- Notification listener: ${if (notificationListener) "GRANTED" else "NOT GRANTED"}. Without it, JARVIS cannot read other apps' notifications.")
            appendLine("- App usage access: ${if (usageAccess) "GRANTED" else "NOT GRANTED"}. Without it, JARVIS cannot use usage stats to identify foreground app.")
            appendLine("- Display over other apps: ${if (overlay) "GRANTED" else "NOT GRANTED"}. Only needed for floating overlay.")
            appendLine("- Modify system settings: ${if (writeSettings) "GRANTED" else "NOT GRANTED"}. Only supported settings controls can use it.")
            appendLine("- All files access: ${if (allFiles) "GRANTED" else "NOT GRANTED / NOT AVAILABLE"}. Broad storage access is not assumed or required for normal tasks.")
            appendLine("- Exact alarms: ${if (exactAlarms) "AVAILABLE" else "NOT AVAILABLE"}. Inexact reminders may still be possible.")
            appendLine("- Notifications enabled: $notifications; battery optimization active: $batteryOptimized.")
            appendLine()
            appendLine("WHAT I CAN DO RIGHT NOW:")
            appendLine("- Launch visible installed apps using Android launch intents.")
            appendLine("- Read/control supported visible screen elements only when Accessibility is enabled AND connected: ${accessibilityEnabled && accessibilityConnected}.")
            appendLine("- Use voice input only when microphone permission is granted: ${granted(android.Manifest.permission.RECORD_AUDIO)}; background microphone also depends on foreground-service and Android/OEM policy.")
            appendLine("- Show ChatWork notifications: $notifications.")
            appendLine("- Read other apps' notifications only when notification listener is granted: $notificationListener.")
            appendLine("- Use app-usage history only when usage access is granted: $usageAccess.")
            appendLine("- Create local reminders with the permissions and alarm capabilities currently available; exact timing may be restricted.")
            appendLine("- Use internet-backed features only while a network connection and the relevant provider/configuration are available.")
            appendLine()
            appendLine("WHAT I CANNOT ASSUME OR DO:")
            appendLine("- I cannot grant myself permissions, bypass Android security, or change a permission without the user using Android settings/system prompt.")
            appendLine("- I cannot read another app's private database, passwords, OTPs, secure screens or protected content.")
            appendLine("- I cannot guarantee control of every app; custom-drawn/secure UI, unsupported controls and OEM restrictions may block automation.")
            appendLine("- I cannot force-stop arbitrary apps, silently toggle restricted system settings, or guarantee background execution after Android/OEM kills a process.")
            appendLine("- Contacts, SMS, location, call recording and broad media access are not assumed. A feature must declare/request the specific permission and receive user approval.")
            appendLine("- Payments, purchases, sending sensitive messages, deleting data and other irreversible actions require explicit user confirmation.")
            appendLine()
            appendLine("PLANNING RULE: Select only a capability marked ready. If permission is missing, explain what it enables, why the task needs it, and open the matching Android permission guide. Never claim an action succeeded until its result is verified.")
        }
    }

    fun permissionHelp(context: Context): String = buildString {
        appendLine("JARVIS permission guide")
        appendLine("1. Open ChatWork → JARVIS System Permissions.")
        appendLine("2. Select the feature you want to use and read why it needs access.")
        appendLine("3. Tap its settings button. Android/Realme opens the relevant system page.")
        appendLine("4. You choose Allow / Don't allow. JARVIS cannot choose for you.")
        appendLine("5. Return to ChatWork and refresh the capability report; the live status is checked again.")
        appendLine("Only grant the minimum access needed. You can revoke it later in Android Settings → Apps → ChatWork → Permissions or Special app access.")
    }
}

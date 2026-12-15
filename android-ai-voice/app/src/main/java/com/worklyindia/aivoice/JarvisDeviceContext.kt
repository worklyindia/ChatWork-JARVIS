package com.worklyindia.aivoice

import android.app.ActivityManager
import android.app.NotificationManager
import android.bluetooth.BluetoothAdapter
import android.hardware.SensorManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.nfc.NfcAdapter
import android.util.DisplayMetrics
import android.view.WindowManager
import android.os.Environment
import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.app.PendingIntent
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.app.usage.NetworkStats
import android.app.usage.NetworkStatsManager
import android.net.TrafficStats
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import android.os.Process
import android.os.SystemClock
import android.os.StatFs
import android.provider.Settings
import android.telephony.TelephonyManager
import android.Manifest
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.text.DateFormat
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import com.google.android.gms.location.ActivityRecognition
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/** Fresh Android device context. Usage history requires explicit Usage Access; weather is opt-in per query and requires location permission. */
object JarvisDeviceContext {
    /**
     * Warm the lightweight system snapshot away from the UI thread when ChatWork opens.
     * The explicit scan path below always samples again; it never labels cached data as live.
     */
    private val scanExecutor = java.util.concurrent.Executors.newSingleThreadExecutor { task ->
        Thread(task, "ChatWork-LiveDeviceScan").apply { isDaemon = true }
    }

    @Volatile private var lastWarmSnapshot: String? = null
    @Volatile private var lastWarmAt: Long = 0L

    fun prewarm(context: Context) {
        val app = context.applicationContext
        scanExecutor.execute {
            runCatching { snapshot(app) }.onSuccess {
                lastWarmSnapshot = it
                lastWarmAt = android.os.SystemClock.elapsedRealtime()
            }
        }
    }

    /**
     * Explicit device questions take a fresh sample. This function is called by the
     * chat's worker executor, so Android UI remains responsive while data is collected.
     * No stale prewarm result is substituted for a requested live scan.
     */
    fun snapshotForChat(context: Context, includeWeather: Boolean = false): String {
        val fresh = snapshot(context.applicationContext)
        lastWarmSnapshot = fresh
        lastWarmAt = android.os.SystemClock.elapsedRealtime()
        return buildString {
            append(fresh)
            appendLine()
            appendLine("Freshness: sampled during this chat request; not a cached reading.")
            appendLine("Coverage: this snapshot currently includes only the fields explicitly listed above. It does not contain GPS/location, app usage history, per-app data usage, sensor inventory, step count, CPU temperature, or detailed storage breakdown. Do not infer or invent those values.")
            if (includeWeather) append("Weather: not included in this device-only snapshot; use a weather service only if one is configured.")
        }
    }
    // Keep the expensive hardware/usage/location scan off the chat request path.
    // A single background refresh warms the snapshot; chat reads the latest cached copy.
    private val refreshExecutor = Executors.newSingleThreadExecutor { task ->
        Thread(task, "ChatWork-DeviceContext").apply { isDaemon = true }
    }
    private val refreshInProgress = AtomicBoolean(false)
    @Volatile private var cachedSnapshot: String? = null
    @Volatile private var cachedAtMs: Long = 0L
    @Volatile private var refreshFinished = CountDownLatch(0)
    private const val SNAPSHOT_CACHE_TTL_MS = 90_000L

    fun prewarm(context: Context) {
        refreshInBackground(context.applicationContext)
    }

    fun snapshotForChat(context: Context, includeWeather: Boolean = false): String {
        val now = SystemClock.elapsedRealtime()
        val cached = cachedSnapshot
        if (!cached.isNullOrBlank()) {
            if (now - cachedAtMs >= SNAPSHOT_CACHE_TTL_MS) refreshInBackground(context.applicationContext)
            if (!includeWeather) return cached
            // Weather is a separate optional network lookup; don't hold up the device scan.
            return cached + "\nWeather: " + (runCatching { readWeather(context.applicationContext) }.getOrNull() ?: "Unavailable; weather lookup did not finish.")
        }
        // Never run the full inventory synchronously on JARVIS's reply thread. Start it
        // in the dedicated worker and return a small immediate snapshot for this reply.
        refreshInBackground(context.applicationContext)
        // Give an already-running/prewarmed scan a short bounded window to finish.
        // This wait is on JARVIS's background reply worker, never the Android UI thread.
        runCatching { refreshFinished.await(1_400L, TimeUnit.MILLISECONDS) }
        val completed = cachedSnapshot
        if (!completed.isNullOrBlank()) return completed
        return quickSnapshot(context.applicationContext) +
            "\nFull device inventory is still being collected in the background. This reply contains the fast snapshot only; do not claim the full scan is complete or invent missing details."
    }

    private fun quickSnapshot(context: Context): String {
        val app = context.applicationContext
        val now = System.currentTimeMillis()
        val date = DateFormat.getDateTimeInstance(DateFormat.FULL, DateFormat.MEDIUM, Locale.getDefault()).format(Date(now))
        val battery = app.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = battery?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = battery?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
        val batteryPercent = if (level >= 0 && scale > 0) level * 100 / scale else null
        val batteryStatus = battery?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val charging = when (batteryStatus) {
            BatteryManager.BATTERY_STATUS_CHARGING -> "Charging"
            BatteryManager.BATTERY_STATUS_FULL -> "Full"
            BatteryManager.BATTERY_STATUS_DISCHARGING -> "Discharging"
            else -> "Unknown"
        }
        val memory = ActivityManager.MemoryInfo().also {
            (app.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(it)
        }
        val connectivity = app.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val caps = connectivity.activeNetwork?.let { connectivity.getNetworkCapabilities(it) }
        val network = when {
            caps == null -> "Offline/unknown"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "Mobile data"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "Ethernet"
            else -> "Connected"
        }
        val stat = StatFs(app.filesDir.absolutePath)
        val version = runCatching {
            val info = if (Build.VERSION.SDK_INT >= 33) app.packageManager.getPackageInfo(app.packageName, PackageManager.PackageInfoFlags.of(0)) else {
                @Suppress("DEPRECATION") app.packageManager.getPackageInfo(app.packageName, 0)
            }
            "${info.versionName ?: "unknown"} (${if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else info.versionCode.toLong()})"
        }.getOrDefault("Unavailable")
        val power = app.getSystemService(Context.POWER_SERVICE) as PowerManager
        return buildString {
            appendLine("LIVE DEVICE CONTEXT (fast snapshot):")
            appendLine("Date/time: $date; timezone: ${TimeZone.getDefault().id}")
            appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL}; Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
            appendLine("ChatWork version: $version")
            appendLine("Battery: ${batteryPercent?.let { "$it%" } ?: "Unavailable"}; $charging; power saver ${if (power.isPowerSaveMode) "On" else "Off"}")
            appendLine("RAM: ${memory.availMem / MB} MB free / ${memory.totalMem / MB} MB total; low memory ${memory.lowMemory}")
            appendLine("Internal storage: ${bytes(stat.totalBytes - stat.availableBytes)} used / ${bytes(stat.availableBytes)} free / ${bytes(stat.totalBytes)} total")
            appendLine("Network: $network; validated internet ${caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true}; metered ${connectivity.isActiveNetworkMetered}")
            appendLine("CPU: ${Runtime.getRuntime().availableProcessors()} available cores; ABIs ${Build.SUPPORTED_ABIS.joinToString(", ")}")
        }
    }

    private fun refreshInBackground(context: Context) {
        if (!refreshInProgress.compareAndSet(false, true)) return
        val finished = CountDownLatch(1)
        refreshFinished = finished
        refreshExecutor.execute {
            try {
                val fresh = snapshot(context, includeWeather = false)
                cachedSnapshot = fresh
                cachedAtMs = SystemClock.elapsedRealtime()
            } catch (_: Exception) {
                // Keep the previous snapshot; a transient Android/OEM failure must not
                // erase useful device context or block the next JARVIS reply.
            } finally {
                refreshInProgress.set(false)
                finished.countDown()
            }
        }
    }
    fun snapshot(context: Context, now: Long = System.currentTimeMillis(), includeWeather: Boolean = false): String {
        val app = context.applicationContext
        val locale = Locale.getDefault()
        val date = DateFormat.getDateInstance(DateFormat.FULL, locale).format(Date(now))
        val time = DateFormat.getTimeInstance(DateFormat.LONG, locale).format(Date(now))
        val zone = TimeZone.getDefault()
        val hour = Calendar.getInstance().apply { timeInMillis = now }.get(Calendar.HOUR_OF_DAY)
        val part = when (hour) { in 5..11 -> "Morning"; in 12..16 -> "Afternoon"; in 17..20 -> "Evening"; else -> "Night" }

        val battery = app.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = battery?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = battery?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
        val percent = if (level >= 0 && scale > 0) (level * 100 / scale).coerceIn(0, 100) else null
        val status = battery?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val plugged = battery?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0
        val charging = when {
            status == BatteryManager.BATTERY_STATUS_FULL -> "Full"
            status == BatteryManager.BATTERY_STATUS_CHARGING -> "Charging"
            plugged != 0 -> "Connected to power"
            status == BatteryManager.BATTERY_STATUS_DISCHARGING -> "Discharging"
            else -> "Unknown"
        }

        val power = app.getSystemService(Context.POWER_SERVICE) as PowerManager
        val memory = ActivityManager.MemoryInfo().also { (app.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(it) }
        val connectivity = app.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val caps = connectivity.activeNetwork?.let { connectivity.getNetworkCapabilities(it) }
        val network = when {
            caps == null -> "Offline/unknown"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "Mobile data"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "Ethernet"
            else -> "Connected"
        }

        val audio = app.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        fun volume(stream: Int): String {
            val max = audio.getStreamMaxVolume(stream).coerceAtLeast(1)
            val current = audio.getStreamVolume(stream)
            return "$current/$max (${current * 100 / max}%)"
        }
        val ringer = when (audio.ringerMode) {
            AudioManager.RINGER_MODE_SILENT -> "Silent"
            AudioManager.RINGER_MODE_VIBRATE -> "Vibrate"
            else -> "Ring"
        }
        val brightness = runCatching { Settings.System.getInt(app.contentResolver, Settings.System.SCREEN_BRIGHTNESS) * 100 / 255 }.getOrNull()
        val autoBrightness = runCatching { Settings.System.getInt(app.contentResolver, Settings.System.SCREEN_BRIGHTNESS_MODE) == Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC }.getOrNull()
        val timeout = runCatching { Settings.System.getInt(app.contentResolver, Settings.System.SCREEN_OFF_TIMEOUT) / 1000 }.getOrNull()
        val stat = StatFs(app.filesDir.absolutePath)
        val totalStorage = stat.totalBytes
        val freeStorage = stat.availableBytes
        val appStorageBreakdown = listOf(
            "files" to app.filesDir,
            "cache" to app.cacheDir,
            "code cache" to app.codeCacheDir,
            "no-backup" to app.noBackupFilesDir,
            "databases" to File(app.applicationInfo.dataDir, "databases"),
            "shared preferences" to File(app.applicationInfo.dataDir, "shared_prefs")
        ).joinToString("; ") { (label, directory) ->
            "$label ${bytes(directorySize(directory))}"
        }
        val appDataDir = File(app.applicationInfo.dataDir)
        val appDataTotal = directorySize(appDataDir)
        val appThreadCount = runCatching {
            File("/proc/self/status").useLines { lines ->
                lines.firstOrNull { it.startsWith("Threads:") }?.substringAfter(":")?.trim()?.toIntOrNull()
            }
        }.getOrNull()
        val apps = runCatching {
            val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            val matches = if (Build.VERSION.SDK_INT >= 33) app.packageManager.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0)) else {
                @Suppress("DEPRECATION") app.packageManager.queryIntentActivities(intent, 0)
            }
            matches.mapNotNull { it.activityInfo?.applicationInfo }.distinctBy { it.packageName }
                .mapNotNull { info -> runCatching { app.packageManager.getApplicationLabel(info).toString() }.getOrNull() }.sorted()
        }.getOrDefault(emptyList())

        val usage = if (hasUsageAccess(app)) runCatching { readUsage(app, now) }.getOrNull() else null
        val networkUsage = readNetworkUsage(app, now, app.checkSelfPermission(Manifest.permission.READ_PHONE_STATE) == PackageManager.PERMISSION_GRANTED, hasUsageAccess(app))
        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val today = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(now))
        val chargeCount = if (prefs.getString(KEY_CHARGE_DATE, "") == today) prefs.getInt(KEY_CHARGE_COUNT, 0) else 0
        val poweredOffMs = if (prefs.getString(KEY_POWERED_OFF_DATE, "") == today) prefs.getLong(KEY_POWERED_OFF_MS, 0L) else 0L
        val weather = if (includeWeather) readWeather(app) else null
        val activity = readActivity(app, now)
        val currentLocation = readCurrentLocation(app)
        val batteryManager = app.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
        fun batteryProperty(property: Int): Int? = batteryManager.getIntProperty(property).takeIf { it != Int.MIN_VALUE && it >= 0 }
        val chargeCounterUah = batteryProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER)
        val currentNowUa = batteryManager.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW).takeIf { it != Int.MIN_VALUE }
        val currentAverageUa = batteryManager.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_AVERAGE).takeIf { it != Int.MIN_VALUE }
        val energyNwh = batteryManager.getLongProperty(BatteryManager.BATTERY_PROPERTY_ENERGY_COUNTER).takeIf { it > 0L }
        val chargeEtaMs = if (Build.VERSION.SDK_INT >= 28) runCatching { batteryManager.computeChargeTimeRemaining() }.getOrNull()?.takeIf { it > 0L } else null
        val elapsedMs = android.os.SystemClock.elapsedRealtime()
        val windowManager = app.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val uptimeMs = android.os.SystemClock.uptimeMillis()
        val supportedRefreshRates = runCatching {
            @Suppress("DEPRECATION") windowManager.defaultDisplay.supportedModes
                .map { String.format(Locale.US, "%.1f", it.refreshRate) }.distinct().sorted()
        }.getOrDefault(emptyList())
        val phoneStateGranted = app.checkSelfPermission(Manifest.permission.READ_PHONE_STATE) == PackageManager.PERMISSION_GRANTED
        val telephony = app.getSystemService(Context.TELEPHONY_SERVICE) as TelephonyManager
        fun networkTypeName(type: Int): String = when (type) {
            TelephonyManager.NETWORK_TYPE_GPRS -> "2G GPRS"
            TelephonyManager.NETWORK_TYPE_EDGE -> "2G EDGE"
            TelephonyManager.NETWORK_TYPE_UMTS -> "3G UMTS"
            TelephonyManager.NETWORK_TYPE_CDMA -> "2G CDMA"
            TelephonyManager.NETWORK_TYPE_1xRTT -> "2G 1xRTT"
            TelephonyManager.NETWORK_TYPE_HSDPA -> "3G HSDPA"
            TelephonyManager.NETWORK_TYPE_HSUPA -> "3G HSUPA"
            TelephonyManager.NETWORK_TYPE_HSPA -> "3G HSPA"
            TelephonyManager.NETWORK_TYPE_IDEN -> "2G iDEN"
            TelephonyManager.NETWORK_TYPE_EVDO_0 -> "3G EVDO"
            TelephonyManager.NETWORK_TYPE_EVDO_A -> "3G EVDO"
            TelephonyManager.NETWORK_TYPE_EVDO_B -> "3G EVDO"
            TelephonyManager.NETWORK_TYPE_LTE -> "4G LTE"
            TelephonyManager.NETWORK_TYPE_EHRPD -> "3G eHRPD"
            TelephonyManager.NETWORK_TYPE_HSPAP -> "3G HSPA+"
            TelephonyManager.NETWORK_TYPE_GSM -> "2G GSM"
            TelephonyManager.NETWORK_TYPE_TD_SCDMA -> "3G TD-SCDMA"
            TelephonyManager.NETWORK_TYPE_IWLAN -> "Wi-Fi calling"
            TelephonyManager.NETWORK_TYPE_NR -> "5G NR"
            else -> "Unknown ($type)"
        }
        val simNetwork = if (phoneStateGranted) runCatching {
            val signal = telephony.signalStrength
            val dbm = signal?.cellSignalStrengths?.mapNotNull { it.dbm.takeIf { value -> value in -150..-1 } }?.maxOrNull()
            val dataState = when (telephony.dataState) {
                TelephonyManager.DATA_CONNECTED -> "Connected"
                TelephonyManager.DATA_CONNECTING -> "Connecting"
                TelephonyManager.DATA_DISCONNECTED -> "Disconnected"
                TelephonyManager.DATA_SUSPENDED -> "Suspended"
                else -> "Unknown"
            }
            "SIM state ${when (telephony.simState) {
                TelephonyManager.SIM_STATE_READY -> "Ready"
                TelephonyManager.SIM_STATE_ABSENT -> "Absent"
                TelephonyManager.SIM_STATE_PIN_REQUIRED -> "PIN required"
                TelephonyManager.SIM_STATE_PUK_REQUIRED -> "PUK required"
                TelephonyManager.SIM_STATE_NETWORK_LOCKED -> "Network locked"
                TelephonyManager.SIM_STATE_NOT_READY -> "Not ready"
                else -> "Unknown"
            }}; carrier ${telephony.networkOperatorName.ifBlank { "Unavailable" }}; data network ${networkTypeName(telephony.dataNetworkType)}; voice network ${networkTypeName(telephony.voiceNetworkType)}; data state $dataState; signal level ${signal?.level?.let { "$it/4" } ?: "Unavailable"}; signal dBm ${dbm?.toString() ?: "Unavailable"}; roaming ${telephony.isNetworkRoaming}"
        }.getOrDefault("Unavailable (telephony access restricted by Android/OEM)") else "Unavailable (READ_PHONE_STATE permission not granted)"
        val dataSaver = when (connectivity.restrictBackgroundStatus) {
            ConnectivityManager.RESTRICT_BACKGROUND_STATUS_ENABLED -> "On"
            ConnectivityManager.RESTRICT_BACKGROUND_STATUS_DISABLED -> "Off"
            ConnectivityManager.RESTRICT_BACKGROUND_STATUS_WHITELISTED -> "Whitelisted"
            else -> "Unavailable"
        }
        fun permissionState(permission: String): String =
            if (app.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED) "Granted" else "Not granted"
        val notificationPermission = if (Build.VERSION.SDK_INT >= 33) permissionState(Manifest.permission.POST_NOTIFICATIONS) else "Not required on this Android version"
        val appPermissions = listOf(
            "Microphone" to Manifest.permission.RECORD_AUDIO,
            "Camera" to Manifest.permission.CAMERA,
            "Fine location" to Manifest.permission.ACCESS_FINE_LOCATION,
            "Coarse location" to Manifest.permission.ACCESS_COARSE_LOCATION,
            "Phone state" to Manifest.permission.READ_PHONE_STATE,
            "Contacts" to Manifest.permission.READ_CONTACTS,
            "Calendar" to Manifest.permission.READ_CALENDAR,
            "Call log" to Manifest.permission.READ_CALL_LOG,
            "Activity recognition" to Manifest.permission.ACTIVITY_RECOGNITION
        ).joinToString("; ") { "${it.first}: ${permissionState(it.second)}" }
        val sensors = runCatching {
            (app.getSystemService(Context.SENSOR_SERVICE) as SensorManager).getSensorList(Sensor.TYPE_ALL)
                .map { sensor -> "${sensor.name} (${sensor.vendor}, ${sensor.stringType})" }.distinct().sorted()
        }.getOrDefault(emptyList())
        val features = runCatching {
            app.packageManager.systemAvailableFeatures.mapNotNull { it.name }.distinct().sorted()
        }.getOrDefault(emptyList())
        val display = DisplayMetrics().also { @Suppress("DEPRECATION") windowManager.defaultDisplay.getRealMetrics(it) }
        val displayRotation = runCatching { @Suppress("DEPRECATION") windowManager.defaultDisplay.rotation }.getOrNull()?.let {
            when (it) { 0 -> "Portrait/default"; 1 -> "Landscape"; 2 -> "Reverse portrait"; 3 -> "Reverse landscape"; else -> "Unknown" }
        } ?: "Unavailable"
        val fontScale = runCatching { app.resources.configuration.fontScale }.getOrNull()
        val locales = if (Build.VERSION.SDK_INT >= 24) app.resources.configuration.locales.toLanguageTags() else Locale.getDefault().toLanguageTag()
        val uiMode = when (app.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) {
            android.content.res.Configuration.UI_MODE_NIGHT_YES -> "Dark"
            android.content.res.Configuration.UI_MODE_NIGHT_NO -> "Light"
            else -> "System/default"
        }
        val refreshRate = runCatching { @Suppress("DEPRECATION") windowManager.defaultDisplay.refreshRate }.getOrNull()
        val externalStorage = runCatching {
            val external = StatFs(Environment.getExternalStorageDirectory().absolutePath)
            "used ${bytes(external.totalBytes - external.availableBytes)} / ${bytes(external.totalBytes)} total; free ${bytes(external.availableBytes)}"
        }.getOrNull() ?: "Unavailable"
        val bluetooth = runCatching { BluetoothAdapter.getDefaultAdapter()?.isEnabled?.let { if (it) "On" else "Off" } ?: "Not supported" }.getOrDefault("Permission/status unavailable")
        val nfc = runCatching { NfcAdapter.getDefaultAdapter(app)?.isEnabled?.let { if (it) "On" else "Off" } ?: "Not supported" }.getOrDefault("Unavailable")
        val airplane = runCatching { Settings.Global.getInt(app.contentResolver, Settings.Global.AIRPLANE_MODE_ON) == 1 }.getOrNull()
        val locationEnabled = runCatching { (app.getSystemService(Context.LOCATION_SERVICE) as LocationManager).isLocationEnabled }.getOrNull()
        val notificationManager = app.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val dnd = runCatching {
            when (notificationManager.currentInterruptionFilter) {
                NotificationManager.INTERRUPTION_FILTER_ALL -> "Off"
                NotificationManager.INTERRUPTION_FILTER_PRIORITY -> "Priority only"
                NotificationManager.INTERRUPTION_FILTER_NONE -> "Total silence"
                NotificationManager.INTERRUPTION_FILTER_ALARMS -> "Alarms only"
                else -> "Unknown"
            }
        }.getOrDefault("Unavailable")
        val cpuRuntime = Runtime.getRuntime()
        val cpu = "cores ${cpuRuntime.availableProcessors()}; supported ABIs ${Build.SUPPORTED_ABIS.joinToString(", ")}; 64-bit ABIs ${Build.SUPPORTED_64_BIT_ABIS.joinToString(", ").ifBlank { "None reported" }}; app process ${if (Build.VERSION.SDK_INT >= 23) if (Process.is64Bit()) "64-bit" else "32-bit" else "unknown bitness"}"
        val appHeapUsed = (cpuRuntime.totalMemory() - cpuRuntime.freeMemory()).coerceAtLeast(0L)
        val appHeapMax = cpuRuntime.maxMemory()
        val nativeHeapUsed = android.os.Debug.getNativeHeapAllocatedSize()
        val processPssKb = runCatching {
            (app.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager)
                .getProcessMemoryInfo(intArrayOf(Process.myPid())).firstOrNull()?.totalPss
        }.getOrNull()
        val appInstallInfo = runCatching {
            val info = if (Build.VERSION.SDK_INT >= 33) app.packageManager.getPackageInfo(app.packageName, PackageManager.PackageInfoFlags.of(0)) else {
                @Suppress("DEPRECATION") app.packageManager.getPackageInfo(app.packageName, 0)
            }
            "first installed ${DateFormat.getDateTimeInstance().format(Date(info.firstInstallTime))}; last updated ${DateFormat.getDateTimeInstance().format(Date(info.lastUpdateTime))}"
        }.getOrDefault("Unavailable")
        val bootCount = if (Build.VERSION.SDK_INT >= 24) runCatching {
            Settings.Global.getInt(app.contentResolver, Settings.Global.BOOT_COUNT).toString()
        }.getOrDefault("Unavailable") else "Not exposed on this Android version"
        val clockFormat = runCatching {
            if (Settings.System.getString(app.contentResolver, Settings.System.TIME_12_24) == "24") "24-hour" else "12-hour"
        }.getOrDefault("Unavailable")
        val appVersion = runCatching {
            val info = if (Build.VERSION.SDK_INT >= 33) app.packageManager.getPackageInfo(app.packageName, PackageManager.PackageInfoFlags.of(0)) else {
                @Suppress("DEPRECATION") app.packageManager.getPackageInfo(app.packageName, 0)
            }
            "${info.versionName ?: "unknown"} (${if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else info.versionCode.toLong()})"
        }.getOrDefault("Unavailable")
        val appSdkInfo = "target SDK ${app.applicationInfo.targetSdkVersion}; min SDK ${if (Build.VERSION.SDK_INT >= 24) app.applicationInfo.minSdkVersion else "Unavailable on this Android version"}"
        val installSource = runCatching {
            val installer = if (Build.VERSION.SDK_INT >= 30) {
                app.packageManager.getInstallSourceInfo(app.packageName).installingPackageName
            } else {
                @Suppress("DEPRECATION") app.packageManager.getInstallerPackageName(app.packageName)
            }
            when (installer) {
                "com.android.vending" -> "Google Play Store"
                "com.google.android.packageinstaller", "com.android.packageinstaller" -> "Android package installer"
                null, "" -> "Unknown / sideloaded"
                else -> installer
            }
        }.getOrDefault("Unavailable")

        return buildString {
            appendLine("LIVE DEVICE CONTEXT (fresh local snapshot; do not guess unavailable values):")
            appendLine("Date/time: $date, $time; timezone: ${zone.id}; period: $part")
            appendLine("Device name: ${deviceName(app)}")
            appendLine("Manufacturer/model: ${Build.MANUFACTURER} ${Build.MODEL}; device: ${Build.DEVICE}")
            appendLine("Android: ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}); build: ${Build.DISPLAY}; security patch: ${Build.VERSION.SECURITY_PATCH}")
            appendLine("Hardware: product ${Build.PRODUCT}; board ${Build.BOARD}; hardware ${Build.HARDWARE}; CPU $cpu")
            appendLine("ChatWork version: $appVersion; $appInstallInfo")
            appendLine("ChatWork Android compatibility: $appSdkInfo; install source: $installSource")
            appendLine("System clock format: $clockFormat; Android boot count since factory reset (if exposed): $bootCount")
            val batteryHealth = when (battery?.getIntExtra(BatteryManager.EXTRA_HEALTH, -1) ?: -1) {
                BatteryManager.BATTERY_HEALTH_GOOD -> "Good"
                BatteryManager.BATTERY_HEALTH_DEAD -> "Dead"
                BatteryManager.BATTERY_HEALTH_OVER_VOLTAGE -> "Over-voltage"
                BatteryManager.BATTERY_HEALTH_UNSPECIFIED_FAILURE -> "Unspecified failure"
                BatteryManager.BATTERY_HEALTH_COLD -> "Cold"
                else -> "Unavailable"
            }
            val voltageMv = battery?.getIntExtra(BatteryManager.EXTRA_VOLTAGE, -1) ?: -1
            val batteryType = battery?.getStringExtra(BatteryManager.EXTRA_TECHNOLOGY)?.takeIf { it.isNotBlank() } ?: "Unavailable"
            val cycleCount = if (Build.VERSION.SDK_INT >= 34) battery?.getIntExtra("cycle_count", -1) ?: -1 else -1
            appendLine("Battery: ${percent?.let { "$it%" } ?: "Unavailable"}; $charging; health: $batteryHealth; voltage: ${if (voltageMv > 0) "$voltageMv mV" else "Unavailable"}; chemistry: $batteryType; cycle count: ${if (cycleCount >= 0) cycleCount.toString() else "Not exposed by Android build"}")
            appendLine("Charger connections recorded today by ChatWork: $chargeCount (tracking begins after feature installation)")
            appendLine("Phone powered-off duration today: ${duration(poweredOffMs)} (clean shutdown/reboot intervals only; unexpected power loss may not be recorded)")
            appendLine("Battery electrical data: charge counter ${chargeCounterUah?.let { "$it µAh" } ?: "Unavailable"}; current now ${currentNowUa?.let { String.format(Locale.US, "%.0f mA", it / 1000.0) } ?: "Unavailable"}; average current ${currentAverageUa?.let { String.format(Locale.US, "%.0f mA", it / 1000.0) } ?: "Unavailable"}; energy counter ${energyNwh?.let { String.format(Locale.US, "%.2f mWh", it / 1_000_000.0) } ?: "Unavailable"}; estimated full-charge time ${chargeEtaMs?.let { duration(it) } ?: "Unavailable"}")
            appendLine("Power saver: ${if (power.isPowerSaveMode) "On" else "Off"}; device idle/doze: ${runCatching { power.isDeviceIdleMode }.getOrNull()?.let { if (it) "Yes" else "No" } ?: "Unavailable"}; uptime since boot: ${duration(uptimeMs)}; elapsed since boot incl. sleep: ${duration(elapsedMs)}; estimated deep-sleep time: ${duration((elapsedMs - uptimeMs).coerceAtLeast(0))}")
            appendLine("RAM: ${memory.availMem / MB} MB free / ${memory.totalMem / MB} MB total; low-memory state: ${memory.lowMemory}; low-memory threshold: ${memory.threshold / MB} MB")
            appendLine("ChatWork process memory: PSS ${processPssKb?.let { "$it KB" } ?: "Unavailable"}; Java heap used ${bytes(appHeapUsed)} / max ${bytes(appHeapMax)}; native heap allocated ${bytes(nativeHeapUsed)}")
            appendLine("Internal storage: ${bytes(totalStorage - freeStorage)} used / ${bytes(freeStorage)} free / ${bytes(totalStorage)} total")
            appendLine("ChatWork app storage: private app-data total ${bytes(appDataTotal)}; ${appStorageBreakdown}")
            appendLine("ChatWork process threads: ${appThreadCount?.toString() ?: "Unavailable"}")
            appendLine("SIM/mobile network: $simNetwork")
            appendLine("Today's network data usage: $networkUsage")
            appendLine("Network: $network; validated internet: ${caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true}; metered: ${connectivity.isActiveNetworkMetered}; data saver: $dataSaver; VPN: ${caps?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true}; not-roaming: ${caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_ROAMING) == true}; downstream bandwidth: ${caps?.linkDownstreamBandwidthKbps ?: 0} Kbps; upstream bandwidth: ${caps?.linkUpstreamBandwidthKbps ?: 0} Kbps")
            appendLine("Radios/system: airplane mode ${airplane?.let { if (it) "On" else "Off" } ?: "Unavailable"}; Bluetooth $bluetooth; NFC $nfc; location services ${locationEnabled?.let { if (it) "On" else "Off" } ?: "Unavailable"}; Do Not Disturb $dnd")
            appendLine("Ringer mode: $ringer")
            appendLine("Audio: microphone mute ${audio.isMicrophoneMute}; speakerphone ${audio.isSpeakerphoneOn}; music active ${audio.isMusicActive}; audio mode ${audio.mode}")
            appendLine("Volumes current/max: media ${volume(AudioManager.STREAM_MUSIC)}; ringtone ${volume(AudioManager.STREAM_RING)}; notifications ${volume(AudioManager.STREAM_NOTIFICATION)}; alarm ${volume(AudioManager.STREAM_ALARM)}; calls ${volume(AudioManager.STREAM_VOICE_CALL)}")
            appendLine("Display: ${display.widthPixels}x${display.heightPixels}px; orientation $displayRotation; font scale ${fontScale?.let { String.format(Locale.US, "%.2f", it) } ?: "Unavailable"}; UI theme $uiMode; locales $locales; density ${display.densityDpi} dpi; refresh ${refreshRate?.let { String.format(Locale.US, "%.1f Hz", it) } ?: "Unavailable"}; supported refresh rates: ${supportedRefreshRates.joinToString(", ").ifBlank { "Unavailable" }} Hz; brightness ${brightness?.let { "$it%" } ?: "Unavailable"}; auto-brightness ${autoBrightness?.let { if (it) "On" else "Off" } ?: "Unavailable"}; screen timeout ${timeout?.let { "$it seconds" } ?: "Unavailable"}; screen ${if (power.isInteractive) "On" else "Off"}")
            appendLine("External/shared storage: $externalStorage")
            appendLine("Physical activity today: $activity")
            appendLine("Current location: ${currentLocation ?: "Unavailable; grant location permission and enable Location services. Last-known fix may be unavailable."}")
            appendLine("Available device sensors (${sensors.size}): ${sensors.joinToString("; ").ifBlank { "Unavailable" }}")
            appendLine("Android hardware/software features (${features.size}): ${features.joinToString(", ").ifBlank { "Unavailable" }}")
            appendLine("Installed launchable apps: ${apps.size}; ${apps.take(100).joinToString(", ")}${if (apps.size > 100) " (first 100)" else ""}")
            if (usage == null) appendLine("Screen/app usage history: unavailable; enable ChatWork Usage Access in Android Settings.")
            else {
                appendLine("Today (UsageStats estimate): screen-on ${duration(usage.first)}; screen-off ${duration((now - startOfDay(now) - usage.first).coerceAtLeast(0))}; unlock events ${usage.second}")
                appendLine("Most-used apps today: ${usage.third.ifEmpty { listOf("No usage recorded") }.joinToString("; ")}")
            }
            appendLine("ChatWork permissions: $appPermissions; notifications: $notificationPermission; Usage Access: ${if (hasUsageAccess(app)) "Granted" else "Not granted"}; Modify system settings: ${if (Settings.System.canWrite(app)) "Granted" else "Not granted"}")
            if (includeWeather) appendLine("Current weather: ${weather ?: "Unavailable; location permission and internet are required."}")
            append("Privacy: device details are read locally; step totals use the phone step-counter sensor and are estimated from the first reading ChatWork records each day; location uses Android last-known location only when permission is already granted. No continuous location trail is stored. App usage requires Usage Access. Android/OEM restrictions can hide some metrics.")
        }
    }


    /** Reads the hardware step counter briefly; the cumulative sensor value is converted to a local-day total. */
    private fun readActivity(c: Context, now: Long): String {
        if (Build.VERSION.SDK_INT >= 29 &&
            c.checkSelfPermission(Manifest.permission.ACTIVITY_RECOGNITION) != PackageManager.PERMISSION_GRANTED
        ) return "Unavailable; Activity Recognition permission not granted."
        requestActivityRecognition(c)
        val activityState = latestActivityState(c)
        val manager = c.getSystemService(Context.SENSOR_SERVICE) as SensorManager
        val sensor = manager.getDefaultSensor(Sensor.TYPE_STEP_COUNTER)
            ?: return "Step counter sensor not present on this device."
        val latch = CountDownLatch(1)
        var cumulativeSteps: Float? = null
        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                if (event.sensor.type == Sensor.TYPE_STEP_COUNTER && event.values.isNotEmpty()) {
                    cumulativeSteps = event.values[0]
                    latch.countDown()
                }
            }
            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
        }
        return try {
            if (!manager.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_NORMAL)) {
                return "Step sensor could not be activated."
            }
            latch.await(900, TimeUnit.MILLISECONDS)
            val total = cumulativeSteps?.toLong()
                ?: return "Step sensor did not provide a fresh reading; try again shortly."
            val prefs = c.getSharedPreferences("jarvis_live_activity", Context.MODE_PRIVATE)
            val day = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(now))
            val savedDay = prefs.getString("step_day", null)
            var baseline = prefs.getLong("step_baseline", -1L)
            if (savedDay != day || baseline < 0L || total < baseline) {
                baseline = total
                prefs.edit().putString("step_day", day).putLong("step_baseline", baseline).apply()
            }
            val steps = (total - baseline).coerceAtLeast(0L)
            val distanceKm = steps * 0.75 / 1000.0
            "Detected activity: $activityState. Steps since ChatWork's first sensor reading today: $steps; estimated distance: ${String.format(Locale.US, "%.2f km", distanceKm)} (0.75 m/step estimate). Daily count may be incomplete until first reading; sensor resets/reboots can affect totals. Standing vs sitting is not reliably detectable from step counter alone."
        } catch (_: SecurityException) {
            "Unavailable; Android denied Activity Recognition access."
        } catch (_: Exception) {
            "Unavailable; step sensor read failed."
        } finally {
            runCatching { manager.unregisterListener(listener) }
        }
    }


    private fun requestActivityRecognition(c: Context) {
        if (Build.VERSION.SDK_INT >= 29 &&
            c.checkSelfPermission(Manifest.permission.ACTIVITY_RECOGNITION) != PackageManager.PERMISSION_GRANTED
        ) return
        runCatching {
            val intent = Intent(c, JarvisActivityRecognitionReceiver::class.java)
            val pending = PendingIntent.getBroadcast(
                c, 7301, intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            ActivityRecognition.getClient(c).requestActivityUpdates(10_000L, pending)
        }
    }

    private fun latestActivityState(c: Context): String {
        val prefs = c.getSharedPreferences("jarvis_live_activity", Context.MODE_PRIVATE)
        val label = prefs.getString("activity_label", null) ?: return "waiting for Android activity recognition"
        val timestamp = prefs.getLong("activity_timestamp", 0L)
        val ageMs = (SystemClock.elapsedRealtime() - timestamp).coerceAtLeast(0L)
        if (timestamp <= 0L || ageMs > 15L * 60L * 1000L) return "stale; waiting for a fresh activity update"
        return "$label (confidence ${prefs.getInt("activity_confidence", 0)}%; updated ${ageMs / 1000}s ago)"
    }

    /** Returns only the freshest Android last-known fix; does not create a background tracking history. */
    private fun readCurrentLocation(c: Context): String? {
        val fine = c.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val coarse = c.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (!fine && !coarse) return null
        val manager = c.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        val providers = runCatching { manager.getProviders(true) }.getOrDefault(emptyList())
        var freshFix: Location? = null
        if (Build.VERSION.SDK_INT >= 30) {
            val provider = providers.firstOrNull { it == LocationManager.GPS_PROVIDER }
                ?: providers.firstOrNull { it == LocationManager.NETWORK_PROVIDER }
            if (provider != null) {
                val latch = CountDownLatch(1)
                runCatching {
                    manager.getCurrentLocation(provider, null, c.mainExecutor) { location ->
                        freshFix = location
                        latch.countDown()
                    }
                    latch.await(2500, TimeUnit.MILLISECONDS)
                }
            }
        }
        val fix = freshFix ?: runCatching {
            providers.mapNotNull { provider -> runCatching { manager.getLastKnownLocation(provider) }.getOrNull() }
                .maxByOrNull { it.time }
        }.getOrNull() ?: return null
        val ageSeconds = ((System.currentTimeMillis() - fix.time).coerceAtLeast(0L) / 1000L)
        val address = runCatching {
            val geocoder = android.location.Geocoder(c, Locale.getDefault())
            @Suppress("DEPRECATION")
            geocoder.getFromLocation(fix.latitude, fix.longitude, 1)?.firstOrNull()?.getAddressLine(0)
        }.getOrNull()
        val accuracy = if (fix.hasAccuracy()) String.format(Locale.US, "%.0f m", fix.accuracy) else "unknown"
        return "lat ${String.format(Locale.US, "%.6f", fix.latitude)}, lon ${String.format(Locale.US, "%.6f", fix.longitude)}; accuracy $accuracy; fix age ${ageSeconds}s; provider ${fix.provider ?: "unknown"}; address ${address ?: "not resolved"}"
    }



    /** Daily device-wide mobile/Wi-Fi byte totals from Android network history; no since-boot counter is presented as today's usage. */
    private fun readNetworkUsage(c: Context, now: Long, phoneStateGranted: Boolean, usageAccess: Boolean): String {
        if (!usageAccess) {
            val mobileRx = TrafficStats.getMobileRxBytes()
            val mobileTx = TrafficStats.getMobileTxBytes()
            val sinceBoot = if (mobileRx >= 0L && mobileTx >= 0L) {
                " Mobile since-boot counters: received ${bytes(mobileRx)}, sent ${bytes(mobileTx)} (not today's total)."
            } else ""
            return "Today's mobile/Wi-Fi history unavailable; enable Usage Access in Android Settings.$sinceBoot"
        }
        val manager = c.getSystemService(Context.NETWORK_STATS_SERVICE) as NetworkStatsManager
        val start = startOfDay(now)
        fun query(type: Int, subscriberId: String?): String? = try {
            val bucket = manager.querySummaryForDevice(type, subscriberId, start, now)
            "received ${bytes(bucket.rxBytes)}, sent ${bytes(bucket.txBytes)}, total ${bytes(bucket.rxBytes + bucket.txBytes)}"
        } catch (_: SecurityException) {
            null
        } catch (_: Exception) {
            null
        }
        // Android 10+ restricts subscriber-ID access. Passing null is the documented way to request all mobile networks.
        val mobileSubscriber = if (phoneStateGranted) runCatching {
            (c.getSystemService(Context.TELEPHONY_SERVICE) as TelephonyManager).subscriberId
        }.getOrNull() else null
        val mobile = query(ConnectivityManager.TYPE_MOBILE, mobileSubscriber)
        val wifi = query(ConnectivityManager.TYPE_WIFI, null)
        val mobileText = mobile ?: "Unavailable; Android/carrier did not expose mobile usage history"
        val wifiText = wifi ?: "Unavailable; Android did not expose Wi-Fi usage history"
        return "Mobile data: $mobileText. Wi-Fi: $wifiText. Device-wide Android network history for today since local midnight; may be delayed or restricted by carrier/OEM."
    }

    private fun hasUsageAccess(c: Context): Boolean {
        val ops = c.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
        val mode = if (Build.VERSION.SDK_INT >= 29) ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), c.packageName) else {
            @Suppress("DEPRECATION") ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), c.packageName)
        }
        return mode == AppOpsManager.MODE_ALLOWED
    }

    private fun readUsage(c: Context, now: Long): Triple<Long, Int, List<String>> {
        val start = startOfDay(now)
        val manager = c.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
        // Read the previous day too, so the state at local midnight is known when Android retains it.
        val events = manager.queryEvents((start - 24L * 60L * 60L * 1000L).coerceAtLeast(0), now)
        val event = UsageEvents.Event()
        var interactive = false
        var last = start
        var on = 0L
        var unlocks = 0
        while (events.hasNextEvent()) {
            events.getNextEvent(event)
            val timestamp = event.timeStamp
            when (event.eventType) {
                UsageEvents.Event.SCREEN_INTERACTIVE -> {
                    if (timestamp >= start && !interactive) last = timestamp
                    interactive = true
                }
                UsageEvents.Event.SCREEN_NON_INTERACTIVE -> {
                    if (timestamp >= start && interactive) on += (timestamp - last).coerceAtLeast(0)
                    interactive = false
                    if (timestamp >= start) last = timestamp
                }
                UsageEvents.Event.KEYGUARD_HIDDEN -> if (timestamp >= start) unlocks++
            }
        }
        if (interactive) on += (now - last).coerceAtLeast(0)
        val top = manager.queryUsageStats(UsageStatsManager.INTERVAL_DAILY, start, now).orEmpty()
            .filter { it.totalTimeInForeground > 0 }.sortedByDescending { it.totalTimeInForeground }.take(8).mapNotNull { s ->
                runCatching {
                    val info = if (Build.VERSION.SDK_INT >= 33) c.packageManager.getApplicationInfo(s.packageName, PackageManager.ApplicationInfoFlags.of(0)) else {
                        @Suppress("DEPRECATION") c.packageManager.getApplicationInfo(s.packageName, 0)
                    }
                    "${c.packageManager.getApplicationLabel(info)} ${duration(s.totalTimeInForeground)}"
                }.getOrNull()
            }
        return Triple(on, unlocks, top)
    }

    private fun readWeather(c: Context): String? {
        val fine = c.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val coarse = c.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (!fine && !coarse) return null
        val lm = c.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        val location: Location = runCatching {
            lm.getProviders(true).mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }.maxByOrNull { it.time }
        }.getOrNull() ?: return null
        // Do not attach weather to an old or stale location fix.
        if (System.currentTimeMillis() - location.time > 6L * 60L * 60L * 1000L) return null
        val url = "https://api.open-meteo.com/v1/forecast?latitude=${location.latitude}&longitude=${location.longitude}&current=temperature_2m,relative_humidity_2m,apparent_temperature,weather_code,wind_speed_10m&timezone=auto"
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.connectTimeout = 2500
        connection.readTimeout = 2500
        return try {
            val json = JSONObject(connection.inputStream.bufferedReader().use { it.readText() })
            val current = json.optJSONObject("current") ?: return null
            val units = json.optJSONObject("current_units")
            val code = current.optInt("weather_code", -1)
            val condition = when (code) {
                0 -> "Clear"; 1, 2 -> "Mostly clear/partly cloudy"; 3 -> "Overcast"; 45, 48 -> "Fog"
                51, 53, 55 -> "Drizzle"; 61, 63, 65 -> "Rain"; 71, 73, 75 -> "Snow"
                80, 81, 82 -> "Rain showers"; 95, 96, 99 -> "Thunderstorm"; else -> "Weather code $code"
            }
            val place = runCatching {
                val geocoder = android.location.Geocoder(c, Locale.getDefault())
                @Suppress("DEPRECATION") geocoder.getFromLocation(location.latitude, location.longitude, 1)?.firstOrNull()?.locality
            }.getOrNull() ?: "Current location"
            "$place: ${current.optDouble("temperature_2m")} ${units?.optString("temperature_2m", "°C")}; feels like ${current.optDouble("apparent_temperature")}°; humidity ${current.optInt("relative_humidity_2m")}% ; wind ${current.optDouble("wind_speed_10m")} ${units?.optString("wind_speed_10m", "km/h")}; $condition"
        } catch (_: Exception) { null } finally { connection.disconnect() }
    }

    private fun deviceName(c: Context): String =
        if (Build.VERSION.SDK_INT >= 25) runCatching { Settings.Global.getString(c.contentResolver, Settings.Global.DEVICE_NAME) }.getOrNull()?.takeIf { it.isNotBlank() } ?: "${Build.MANUFACTURER} ${Build.MODEL}"
        else "${Build.MANUFACTURER} ${Build.MODEL}"

    private fun startOfDay(now: Long): Long = Calendar.getInstance().apply {
        timeInMillis = now; set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
    }.timeInMillis

    private fun directorySize(file: File): Long {
        if (!file.exists()) return 0L
        if (file.isFile) return file.length()
        return runCatching { file.listFiles()?.sumOf { directorySize(it) } ?: 0L }.getOrDefault(0L)
    }

    private fun duration(ms: Long): String {
        val mins = ms.coerceAtLeast(0) / 60_000
        return "${mins / 60}h ${mins % 60}m"
    }

    private fun bytes(value: Long): String {
        val gb = value / (1024.0 * 1024.0 * 1024.0)
        return if (gb >= 1) String.format(Locale.US, "%.2f GB", gb) else "${value / MB} MB"
    }

    const val PREFS = "jarvis_device_context"
    const val KEY_CHARGE_DATE = "charge_date"
    const val KEY_CHARGE_COUNT = "charge_count"
    const val KEY_LAST_SHUTDOWN_AT = "last_shutdown_at"
    const val KEY_POWERED_OFF_DATE = "powered_off_date"
    const val KEY_POWERED_OFF_MS = "powered_off_ms"
    private const val MB = 1024L * 1024L
}
package com.worklyindia.aivoice

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import java.text.DateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * A fresh, permission-light snapshot of local time and this Android device.
 * No location, contacts, call logs, identifiers, or microphone data are read.
 */
object JarvisDeviceContext {
    fun snapshot(context: Context, now: Long = System.currentTimeMillis()): String {
        val locale = Locale.getDefault()
        val calendar = Calendar.getInstance().apply { timeInMillis = now }
        val hour = calendar.get(Calendar.HOUR_OF_DAY)
        val part = when (hour) {
            in 5..11 -> "Morning / subah"
            in 12..16 -> "Afternoon / dopahar"
            in 17..20 -> "Evening / shaam"
            else -> "Night / raat"
        }
        val date = DateFormat.getDateInstance(DateFormat.FULL, locale).format(Date(now))
        val time = DateFormat.getTimeInstance(DateFormat.LONG, locale).format(Date(now))
        val zone = TimeZone.getDefault()
        val zoneName = zone.getDisplayName(zone.inDaylightTime(Date(now)), TimeZone.SHORT, locale)

        val batteryIntent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = batteryIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = batteryIntent?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
        val percent = if (level >= 0 && scale > 0) (level * 100 / scale).coerceIn(0, 100) else null
        val status = batteryIntent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val plugged = batteryIntent?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL
        val chargingText = when {
            status == BatteryManager.BATTERY_STATUS_FULL -> "Full"
            charging -> "Charging"
            plugged != 0 -> "Connected to power"
            status == BatteryManager.BATTERY_STATUS_DISCHARGING -> "Discharging"
            else -> "Not charging / unknown"
        }

        val powerManager = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        val memory = ActivityManager.MemoryInfo()
        (context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(memory)
        val connectivity = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val active = connectivity.activeNetwork
        val caps = active?.let { connectivity.getNetworkCapabilities(it) }
        val network = when {
            caps == null -> "Offline / unknown"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "Mobile data"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "Ethernet"
            else -> "Connected"
        }

        return buildString {
            appendLine("LIVE DEVICE CONTEXT (sampled now; use this instead of guessing):")
            appendLine("Local date: $date")
            appendLine("Local time: $time")
            appendLine("Time zone: ${zone.id} (${zoneName})")
            appendLine("Day period: $part")
            appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL}")
            appendLine("Android: ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
            appendLine("Battery: ${percent?.let { "$it%" } ?: "Unavailable"}; $chargingText")
            appendLine("Power saver: ${if (powerManager.isPowerSaveMode) "On" else "Off"}")
            appendLine("Physical RAM available: ${memory.availMem / (1024L * 1024L)} MB of ${memory.totalMem / (1024L * 1024L)} MB (Android system RAM; storage-backed RAM expansion is not included)")
            appendLine("Network: $network")
            append("Privacy: approximate device context only; no GPS/location, personal contacts, or microphone state is collected here.")
        }
    }
}

package com.worklyindia.aivoice

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.os.BatteryManager
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.core.app.NotificationCompat

class ChatWorkChargingPowerReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == ACTION_ACK_CHARGING_ALERT) {
            startMonitor(context, "acknowledge full-charge alert", ChatWorkChargingMonitorService.ACTION_ACKNOWLEDGE)
            return
        }
        // Battery monitoring/audio do not require full-screen-intent access.
        // The service checks that permission only before launching the 100% screen.
        when (intent.action) {
            Intent.ACTION_POWER_CONNECTED -> {
                // Count each physical charger-connected broadcast for today's local history.
                runCatching {
                    val today = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date())
                    val prefs = context.getSharedPreferences(JarvisDeviceContext.PREFS, Context.MODE_PRIVATE)
                    val previousDate = prefs.getString(JarvisDeviceContext.KEY_CHARGE_DATE, "")
                    val count = if (previousDate == today) prefs.getInt(JarvisDeviceContext.KEY_CHARGE_COUNT, 0) else 0
                    prefs.edit().putString(JarvisDeviceContext.KEY_CHARGE_DATE, today)
                        .putInt(JarvisDeviceContext.KEY_CHARGE_COUNT, count + 1).apply()
                }
                // POWER_CONNECTED is the authoritative edge-trigger. Do not gate this
                // on ACTION_BATTERY_CHANGED: immediately after plugging in, some devices
                // still report the previous (not charging) sticky status for a short time.
                // Starting the foreground service here makes it independent of screen
                // state, app visibility and lock-screen state.
                // Pass the physical edge to the service itself. It commits the
                // session state before reading Android's sticky battery snapshot.
                startMonitor(
                    context,
                    "charger connected",
                    ChatWorkChargingMonitorService.ACTION_POWER_CONNECTED
                )
            }
            Intent.ACTION_SHUTDOWN -> {
                // Persist a clean shutdown edge so the next boot can estimate powered-off time.
                context.getSharedPreferences(JarvisDeviceContext.PREFS, Context.MODE_PRIVATE).edit()
                    .putLong(JarvisDeviceContext.KEY_LAST_SHUTDOWN_AT, System.currentTimeMillis()).apply()
            }
            Intent.ACTION_BOOT_COMPLETED -> {
                recordPoweredOffInterval(context)
                // A reboot is not a new plug-in event. Do not replay a pending
                // charging-start clip merely because the monitor is restored.
                prepareBootChargeState(context)
                startMonitor(context, "boot")
            }
            Intent.ACTION_MY_PACKAGE_REPLACED -> {
                // Preserve a genuine pending plug-in event across an app update.
                startMonitor(context, "app update")
            }
            ChatWorkChargingMonitorService.ACTION_RESTORE_MONITOR_NOTIFICATION -> {
                startMonitor(context, "restore notification", ChatWorkChargingMonitorService.ACTION_RESTORE_MONITOR_NOTIFICATION)
            }
            Intent.ACTION_POWER_DISCONNECTED -> {
                // Keep the same foreground service and notification; only change its state to Battery.
                context.sendBroadcast(Intent(ChatWorkChargingCompleteActivity.ACTION_CLOSE_ON_UNPLUG).setPackage(context.packageName))
                startMonitor(context, "charger disconnected", ChatWorkChargingMonitorService.ACTION_POWER_DISCONNECTED)
                android.util.Log.i("ChatWorkCharging", "Charger disconnected; persistent ChatWork notification changed to Battery")
            }
        }
    }

    private fun recordPoweredOffInterval(context: Context) {
        val prefs = context.getSharedPreferences(JarvisDeviceContext.PREFS, Context.MODE_PRIVATE)
        val shutdownAt = prefs.getLong(JarvisDeviceContext.KEY_LAST_SHUTDOWN_AT, 0L)
        if (shutdownAt <= 0L) return
        val now = System.currentTimeMillis()
        val startOfToday = java.util.Calendar.getInstance().apply {
            timeInMillis = now
            set(java.util.Calendar.HOUR_OF_DAY, 0)
            set(java.util.Calendar.MINUTE, 0)
            set(java.util.Calendar.SECOND, 0)
            set(java.util.Calendar.MILLISECOND, 0)
        }.timeInMillis
        val today = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date(now))
        val previousDate = prefs.getString(JarvisDeviceContext.KEY_POWERED_OFF_DATE, "")
        val previousMs = if (previousDate == today) prefs.getLong(JarvisDeviceContext.KEY_POWERED_OFF_MS, 0L) else 0L
        val overlap = (now - maxOf(shutdownAt, startOfToday)).coerceAtLeast(0L)
        prefs.edit()
            .putString(JarvisDeviceContext.KEY_POWERED_OFF_DATE, today)
            .putLong(JarvisDeviceContext.KEY_POWERED_OFF_MS, previousMs + overlap)
            .remove(JarvisDeviceContext.KEY_LAST_SHUTDOWN_AT)
            .apply()
    }

    private fun prepareBootChargeState(context: Context) {
        val sticky = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val status = sticky?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val plugged = sticky?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
        val charging = sticky != null && (
            status == BatteryManager.BATTERY_STATUS_CHARGING ||
                status == BatteryManager.BATTERY_STATUS_FULL ||
                (plugged && status != BatteryManager.BATTERY_STATUS_DISCHARGING)
            )

        val prefs = context.getSharedPreferences(
            ChatWorkChargingMonitorService.PREFS,
            Context.MODE_PRIVATE
        )
        val editor = prefs.edit()
            .putBoolean(ChatWorkChargingMonitorService.KEY_START_ANNOUNCEMENT_PENDING, false)

        if (charging) {
            // The phone was already charging at boot; only restore monitoring.
            editor
                .putBoolean(ChatWorkChargingMonitorService.KEY_CHARGING_SESSION_ACTIVE, true)
                .putBoolean(ChatWorkChargingMonitorService.KEY_STARTED_ANNOUNCED, true)
        } else {
            // The next real POWER_CONNECTED edge may announce a new session.
            editor
                .putBoolean(ChatWorkChargingMonitorService.KEY_CHARGING_SESSION_ACTIVE, false)
                .putBoolean(ChatWorkChargingMonitorService.KEY_STARTED_ANNOUNCED, false)
        }
        editor.commit()
    }

    private fun showProtectionNotification(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(
                NotificationChannel(
                    PROTECTION_CHANNEL,
                    "Battery protection",
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = "Shows that ChatWork battery protection is ready while the phone is not charging"
                    lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                    setShowBadge(false)
                    setSound(null, null)
                }
            )
        }
        val openIntent = PendingIntent.getActivity(
            context,
            PROTECTION_REQUEST_CODE,
            Intent(context, OfflineAiChatActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(context, PROTECTION_CHANNEL)
            .setSmallIcon(R.drawable.ic_chatwork_notification)
            .setContentTitle("ChatWork battery protection")
            .setContentText("Monitoring while your phone is not charging")
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setContentIntent(openIntent)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setOngoing(false)
            .setSilent(true)
            .build()
        manager.notify(PROTECTION_NOTIFICATION_ID, notification)
    }

    private fun startMonitor(
        context: Context,
        reason: String,
        action: String = ChatWorkChargingMonitorService.ACTION_START
    ) {
        val service = Intent(context, ChatWorkChargingMonitorService::class.java)
            .setAction(action)
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                ContextCompat.startForegroundService(context, service)
            } else {
                context.startService(service)
            }
            android.util.Log.i("ChatWorkCharging", "Starting foreground battery monitor: $reason")
        } catch (error: Exception) {
            android.util.Log.e("ChatWorkCharging", "Could not start battery monitor: $reason", error)
            ChatWorkChargingReporter.capture(context, "charging_power_receiver", "error", error, source = reason)
        }
    }

    companion object {
        const val ACTION_ACK_CHARGING_ALERT = "com.worklyindia.chatwork.ACTION_ACK_CHARGING_ALERT"
        private const val PROTECTION_CHANNEL = "workly_battery_protection"
        private const val PROTECTION_NOTIFICATION_ID = 8209
        private const val PROTECTION_REQUEST_CODE = 8209
    }
}

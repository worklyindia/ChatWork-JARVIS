package com.worklyindia.aivoice

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.SystemClock

/**
 * Best-effort recovery for an explicitly active JARVIS microphone foreground service.
 * Android/OEM background-start and exact-alarm restrictions still apply.
 */
class WakeWordNotificationRestoreReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val prefs = context.getSharedPreferences(WakeWordAssistantService.PREFS, Context.MODE_PRIVATE)
        val active = JarvisSettingsStore.read(context).active ||
            prefs.getBoolean(WakeWordAssistantService.KEY_ACTIVE, false)
        if (!active) return

        val serviceIntent = Intent(context, WakeWordAssistantService::class.java)
            .setAction(WakeWordAssistantService.ACTION_RESTORE_NOTIFICATION)
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) context.startForegroundService(serviceIntent)
            else context.startService(serviceIntent)
        }.onFailure { error ->
            prefs.edit()
                .putString("recovery_start_error", "${error.javaClass.simpleName}: ${error.message.orEmpty()}".take(240))
                .apply()
        }
    }

    companion object {
        private const val REQUEST_CODE = 7423

        fun scheduleRecovery(context: Context) {
            val prefs = context.getSharedPreferences(WakeWordAssistantService.PREFS, Context.MODE_PRIVATE)
            val active = JarvisSettingsStore.read(context).active ||
                prefs.getBoolean(WakeWordAssistantService.KEY_ACTIVE, false)
            if (!active) return

            val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            val intent = Intent(context, WakeWordNotificationRestoreReceiver::class.java)
                .setAction(WakeWordAssistantService.ACTION_RESTORE_NOTIFICATION)
            val pending = PendingIntent.getBroadcast(
                context, REQUEST_CODE, intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val triggerAt = SystemClock.elapsedRealtime() + 20_000L
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && alarmManager.canScheduleExactAlarms()) {
                    alarmManager.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAt, pending)
                } else {
                    alarmManager.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAt, pending)
                }
            }.onFailure {
                runCatching { alarmManager.set(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAt, pending) }
            }
        }
    }
}

package com.worklyindia.aivoice

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.Manifest
import android.content.pm.PackageManager
import android.app.NotificationManager
import java.text.DateFormat
import java.util.Date

/** Persists first, schedules second, and reports whether Android granted exact-alarm access. */
object ChatWorkReminderScheduler {
    data class ScheduleResult(val success: Boolean, val message: String, val id: Int? = null, val exact: Boolean = false)

    @Synchronized
    fun schedule(context: Context, reminder: JarvisReminderParser.Reminder): ScheduleResult {
        val app = context.applicationContext
        if (reminder.title.isBlank() || reminder.triggerAtMillis <= System.currentTimeMillis()) {
            return ScheduleResult(false, "Reminder ka future time aur title valid hona chahiye.")
        }
        if (Build.VERSION.SDK_INT >= 33 &&
            app.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return ScheduleResult(false, "Boss, pehle ChatWork notifications allow karein. Phir reminder set kar dunga.")
        val manager = app.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 24 && !manager.areNotificationsEnabled()) {
            return ScheduleResult(false, "Boss, ChatWork notifications abhi blocked hain. Settings mein notifications allow karein.")
        }
        if (Build.VERSION.SDK_INT >= 26) {
            manager.createNotificationChannel(
                android.app.NotificationChannel("chatwork_reminders", "ChatWork reminders", NotificationManager.IMPORTANCE_HIGH)
            )
            if (manager.getNotificationChannel("chatwork_reminders")?.importance == NotificationManager.IMPORTANCE_NONE) {
                return ScheduleResult(false, "Boss, ChatWork reminder notification channel muted hai. App notification settings mein ise enable karein.")
            }
        }

        val prefs = app.getSharedPreferences("chatwork_assistant_tools", Context.MODE_PRIVATE)
        val ids = prefs.getStringSet("reminder_ids", emptySet()).orEmpty().toMutableSet()
        var id = (System.currentTimeMillis() % Int.MAX_VALUE).toInt().coerceAtLeast(1)
        while (id.toString() in ids) id = if (id == Int.MAX_VALUE) 1 else id + 1
        val intent = Intent(app, ChatWorkReminderReceiver::class.java)
            .putExtra("id", id).putExtra("title", reminder.title)
        val pending = PendingIntent.getBroadcast(
            app, id, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val committed = prefs.edit()
            .putString("reminder_title_$id", reminder.title)
            .putString("reminder_repeat_$id", reminder.repeat)
            .putLong("reminder_at_$id", reminder.triggerAtMillis)
            .putStringSet("reminder_ids", (ids + id.toString()).toSet())
            .commit()
        if (!committed) {
            pending.cancel()
            return ScheduleResult(false, "Reminder save nahi ho paya. Dobara try karein.")
        }

        val alarm = app.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        var exact = false
        try {
            if (Build.VERSION.SDK_INT < 31 || alarm.canScheduleExactAlarms()) {
                alarm.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, reminder.triggerAtMillis, pending)
                exact = true
            } else {
                alarm.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, reminder.triggerAtMillis, pending)
            }
        } catch (_: SecurityException) {
            runCatching { alarm.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, reminder.triggerAtMillis, pending) }
                .onFailure {
                    prefs.edit().remove("reminder_title_$id").remove("reminder_repeat_$id")
                        .remove("reminder_at_$id").putStringSet("reminder_ids", ids).commit()
                    pending.cancel()
                    return ScheduleResult(false, "Android ne alarm schedule karne se mana kar diya. Alarm permission check karein.")
                }
        } catch (failure: Exception) {
            prefs.edit().remove("reminder_title_$id").remove("reminder_repeat_$id")
                .remove("reminder_at_$id").putStringSet("reminder_ids", ids).commit()
            pending.cancel()
            return ScheduleResult(false, "Reminder schedule nahi hua: ${failure.message ?: "Android error"}")
        }
        val whenText = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(reminder.triggerAtMillis))
        val accuracy = if (exact) "" else " Android exact-alarm access off hai, isliye notification thodi late aa sakti hai."
        val confirmation = if (reminder.title == "Reminder") {
            "Done Boss! Reminder $whenText ke liye set kar diya hai."
        } else {
            "Done Boss! ${reminder.title} ka reminder $whenText ke liye set kar diya hai."
        }
        return ScheduleResult(true, confirmation + accuracy, id, exact)
    }

    fun scheduleExisting(context: Context, id: Int, title: String, atMillis: Long): Boolean {
        if (atMillis <= System.currentTimeMillis()) return false
        val alarm = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val intent = Intent(context, ChatWorkReminderReceiver::class.java).putExtra("id", id).putExtra("title", title)
        val pending = PendingIntent.getBroadcast(
            context, id, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return try {
            if (Build.VERSION.SDK_INT < 31 || alarm.canScheduleExactAlarms()) {
                alarm.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMillis, pending)
            } else {
                alarm.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMillis, pending)
            }
            true
        } catch (_: SecurityException) {
            runCatching { alarm.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMillis, pending) }.isSuccess
        } catch (_: Exception) { false }
    }
}

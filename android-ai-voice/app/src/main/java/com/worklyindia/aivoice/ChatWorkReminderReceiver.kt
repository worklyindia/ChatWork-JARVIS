package com.worklyindia.aivoice

import android.app.*
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.media.AudioAttributes
import android.media.RingtoneManager

class ChatWorkReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED ||
            intent.action == AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED
        ) {
            rescheduleAfterBoot(context)
            return
        }
        val title = intent.getStringExtra("title") ?: "ChatWork reminder"
        val id = intent.getIntExtra("id", 0)
        val prefs = context.getSharedPreferences("chatwork_assistant_tools", Context.MODE_PRIVATE)
        val repeat = prefs.getString("reminder_repeat_$id", "none") ?: "none"
        if (repeat == "daily" || repeat == "weekly") {
            val scheduledAt = prefs.getLong("reminder_at_$id", System.currentTimeMillis())
            val next = java.util.Calendar.getInstance().apply {
                timeInMillis = scheduledAt
                val field = if (repeat == "daily") java.util.Calendar.DAY_OF_YEAR else java.util.Calendar.WEEK_OF_YEAR
                do { add(field, 1) } while (timeInMillis <= System.currentTimeMillis())
            }.timeInMillis
            prefs.edit().putLong("reminder_at_$id", next).apply()
            ChatWorkReminderScheduler.scheduleExisting(context, id, title, next)
        } else {
            val ids = prefs.getStringSet("reminder_ids", emptySet()).orEmpty().toMutableSet()
            ids.remove(id.toString())
            prefs.edit().remove("reminder_title_$id").remove("reminder_at_$id")
                .remove("reminder_repeat_$id").putStringSet("reminder_ids", ids).apply()
        }

        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26) {
            manager.createNotificationChannel(
                NotificationChannel("chatwork_reminders_v2", "ChatWork reminders", NotificationManager.IMPORTANCE_HIGH).apply {
                    description = "Incoming JARVIS reminder calls and reminder alerts"
                    lockscreenVisibility = android.app.Notification.VISIBILITY_PUBLIC
                    enableVibration(true)
                    vibrationPattern = longArrayOf(0, 700, 450, 700, 450, 1100)
                    setSound(
                        RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE),
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build()
                    )
                }
            )
        }
        fun callIntent(autoAnswer: Boolean = false, reject: Boolean = false) =
            Intent(context, JarvisReminderCallActivity::class.java)
                .putExtra(JarvisReminderCallActivity.EXTRA_ID, id)
                .putExtra(JarvisReminderCallActivity.EXTRA_TITLE, title)
                .putExtra(JarvisReminderCallActivity.EXTRA_AUTO_ANSWER, autoAnswer)
                .putExtra(JarvisReminderCallActivity.EXTRA_REJECT, reject)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)

        val open = PendingIntent.getActivity(
            context, id, callIntent(),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val answer = PendingIntent.getActivity(
            context, id + 100000, callIntent(autoAnswer = true),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val decline = PendingIntent.getActivity(
            context, id + 200000, callIntent(reject = true),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        @Suppress("DEPRECATION")
        val builder = if (Build.VERSION.SDK_INT >= 26) {
            Notification.Builder(context, "chatwork_reminders_v2")
        } else {
            Notification.Builder(context)
        }
        builder
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setCategory(Notification.CATEGORY_CALL)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setPriority(Notification.PRIORITY_MAX)
            .setContentTitle("JARVIS Reminder")
            .setContentText(title)
            .setSubText("Incoming reminder call")
            .setTicker("Incoming JARVIS reminder")
            .setWhen(System.currentTimeMillis())
            .setShowWhen(true)
            .setOngoing(true)
            .setAutoCancel(false)
            .setContentIntent(open)
            .setFullScreenIntent(open, true)

        if (Build.VERSION.SDK_INT >= 31) {
            val caller = android.app.Person.Builder()
                .setName("JARVIS Reminder")
                .setImportant(true)
                .build()
            builder.setStyle(Notification.CallStyle.forIncomingCall(caller, decline, answer))
        } else {
            builder.addAction(android.R.drawable.ic_menu_close_clear_cancel, "Decline", decline)
            builder.addAction(android.R.drawable.ic_menu_call, "Answer", answer)
        }
        val notification = builder.build()
        manager.notify(id, notification)
    }
    private fun rescheduleAfterBoot(context: Context) {
        val prefs = context.getSharedPreferences("chatwork_assistant_tools", Context.MODE_PRIVATE)
        val ids = prefs.getStringSet("reminder_ids", emptySet()).orEmpty()
        val remainingIds = ids.toMutableSet()
        val now = System.currentTimeMillis()
        ids.forEach { rawId ->
            val id = rawId.toIntOrNull() ?: return@forEach
            var at = prefs.getLong("reminder_at_$id", 0L)
            val title = prefs.getString("reminder_title_$id", "ChatWork reminder") ?: "ChatWork reminder"
            val repeat = prefs.getString("reminder_repeat_$id", "none") ?: "none"
            if (at <= now && (repeat == "daily" || repeat == "weekly")) {
                val next = java.util.Calendar.getInstance().apply {
                    timeInMillis = at
                    val field = if (repeat == "daily") java.util.Calendar.DAY_OF_YEAR else java.util.Calendar.WEEK_OF_YEAR
                    do { add(field, 1) } while (timeInMillis <= now)
                }.timeInMillis
                at = next
                prefs.edit().putLong("reminder_at_$id", at).apply()
            } else if (at <= now) {
                remainingIds.remove(rawId)
                prefs.edit().remove("reminder_title_$id").remove("reminder_at_$id")
                    .remove("reminder_repeat_$id").apply()
                return@forEach
            }
            ChatWorkReminderScheduler.scheduleExisting(context, id, title, at)
        }
        if (remainingIds != ids) prefs.edit().putStringSet("reminder_ids", remainingIds).apply()
    }

}

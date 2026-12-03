package com.worklyindia.aivoice

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import java.util.Calendar

/** Opt-in notification-only follow-up. Never launches chat or starts a microphone itself. */
object JarvisProactiveAwareness {
    private const val PREFS = "jarvis_proactive_awareness"
    private const val ENABLED = "enabled"
    private const val LAST_TASK = "last_nudged_task"
    private const val LAST_AT = "last_nudged_at"
    private const val CHANNEL = "jarvis_proactive_followups"
    private const val NOTIFICATION_ID = 9044
    private const val MIN_PAUSED_MS = 30L * 60L * 1000L
    private const val COOLDOWN_MS = 6L * 60L * 60L * 1000L

    fun isEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(ENABLED, false)

    fun setEnabled(context: Context, enabled: Boolean) {
        check(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean(ENABLED, enabled).commit()) { "Could not save proactive-awareness setting." }
    }

    /** Called by the periodic supervisor. Only returns true when a notification was posted. */
    fun maybeNotifyPausedTask(context: Context, task: JarvisAgentTaskManager.Task, now: Long = System.currentTimeMillis()): Boolean {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val hour = Calendar.getInstance().apply { timeInMillis = now }.get(Calendar.HOUR_OF_DAY)
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val notificationPermission = (Build.VERSION.SDK_INT < 33 ||
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) &&
            (Build.VERSION.SDK_INT < 24 || manager.areNotificationsEnabled())
        val alreadyNudged = prefs.getString(LAST_TASK, null) == task.id ||
            now - prefs.getLong(LAST_AT, 0L) < COOLDOWN_MS
        val pausedMinutes = ((now - task.updatedAt).coerceAtLeast(0L) / 60_000L)
            .coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        if (!JarvisAdvancedCorePolicy.maySendProactiveFollowUp(
                optedIn = isEnabled(context),
                taskPaused = task.state == JarvisAgentTaskManager.State.PAUSED,
                pausedMinutes = pausedMinutes,
                notificationPermission = notificationPermission,
                quietHours = hour >= 22 || hour < 8,
                alreadyNudged = alreadyNudged
            )) return false
        if (Build.VERSION.SDK_INT >= 26) {
            manager.createNotificationChannel(NotificationChannel(
                CHANNEL, "JARVIS proactive follow-ups", NotificationManager.IMPORTANCE_DEFAULT
            ).apply { description = "Opt-in reminders to review tasks you asked JARVIS to do." })
            if (manager.getNotificationChannel(CHANNEL)?.importance == NotificationManager.IMPORTANCE_NONE) return false
        }
        val prompt = "My task '${task.request.take(120)}' is paused. Summarize verified progress and ask me before resuming any actions."
        val open = PendingIntent.getActivity(
            context, NOTIFICATION_ID,
            Intent(context, OfflineAiChatActivity::class.java)
                .putExtra(OfflineAiChatActivity.EXTRA_INITIAL_PROMPT, prompt)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val builder = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(context, CHANNEL) else {
            @Suppress("DEPRECATION") Notification.Builder(context)
        }
        val notification = builder.setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("JARVIS follow-up")
            .setContentText("A task is waiting for your review.")
            .setStyle(Notification.BigTextStyle().bigText("Your task is paused: ${task.request.take(180)}. Tap to review progress. JARVIS will not resume actions without your instruction."))
            .setContentIntent(open)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .build()
        return runCatching {
            manager.notify(NOTIFICATION_ID, notification)
            prefs.edit().putString(LAST_TASK, task.id).putLong(LAST_AT, now).commit()
        }.getOrDefault(false)
    }
}

package com.worklyindia.aivoice

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.database.Cursor
import android.net.Uri
import android.os.Build
import android.provider.CalendarContract
import java.text.DateFormat
import java.util.Calendar
import java.util.Date

/**
 * User-approved calendar awareness. Reads event metadata only after READ_CALENDAR
 * permission; never edits, deletes, invites, or syncs calendar contents.
 */
object JarvisDailyAwareness {
    private const val PREFS = "jarvis_daily_awareness"
    private const val ENABLED = "briefing_enabled"
    private const val LAST_BRIEFING_DAY = "last_briefing_day"
    private const val CHANNEL = "jarvis_daily_awareness"
    private const val BRIEFING_ID = 9050
    private const val EVENT_ID_BASE = 9100
    private const val QUIET_START = 22
    private const val QUIET_END = 8

    data class Event(val id: Long, val title: String, val start: Long, val end: Long, val location: String?)

    fun isEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(ENABLED, false)

    fun setEnabled(context: Context, enabled: Boolean): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(ENABLED, enabled).commit()

    fun hasCalendarPermission(context: Context): Boolean =
        context.checkSelfPermission(Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED

    /** Called by WorkManager. The only background work is a local, read-only calendar query and notifications. */
    fun run(context: Context, now: Long = System.currentTimeMillis()) {
        if (!isEnabled(context) || isQuietHours(now)) return
        val events = if (hasCalendarPermission(context)) readUpcomingEvents(context, now) else emptyList()
        events.filter { it.start - now in 0L..60L * 60_000L }
            .take(3).forEach { notifyUpcomingEvent(context, it, now) }

        val calendar = Calendar.getInstance().apply { timeInMillis = now }
        val hour = calendar.get(Calendar.HOUR_OF_DAY)
        if (hour !in 8..10) return
        val dayKey = String.format("%04d-%03d", calendar.get(Calendar.YEAR), calendar.get(Calendar.DAY_OF_YEAR))
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.getString(LAST_BRIEFING_DAY, null) == dayKey) return
        val task = JarvisAgentTaskManager.current(context)
        val reminders = todayReminderTitles(context, now)
        val eventLines = events.take(5).map { event ->
            val time = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(event.start))
            "• $time — ${event.title}"
        }
        val prompt = buildString {
            append("Prepare my daily JARVIS briefing for today. Use only these verified local items and do not perform actions. ")
            if (eventLines.isNotEmpty()) append("Calendar events: ${eventLines.joinToString("; ")}. ")
            if (reminders.isNotEmpty()) append("My reminders: ${reminders.joinToString("; ")}. ")
            if (task?.state == JarvisAgentTaskManager.State.PAUSED) {
                append("A task is paused: ${task.request.take(120)}. Suggest a safe next step, but ask before resuming.")
            } else append("Summarize priorities and ask what I want to focus on.")
        }
        val lines = buildList {
            if (events.isNotEmpty()) add(events.take(2).joinToString(" · ") { DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(it.start)) + " " + it.title })
            if (reminders.isNotEmpty()) add("${reminders.size} reminder(s) today")
            if (task?.state == JarvisAgentTaskManager.State.PAUSED) add("One task needs review")
            if (isEmpty()) add("No calendar events or saved reminders found")
        }
        if (postNotification(context, BRIEFING_ID, "Your daily JARVIS briefing", lines.joinToString(" · "), prompt)) {
            prefs.edit().putString(LAST_BRIEFING_DAY, dayKey).commit()
        }
    }

    private fun readUpcomingEvents(context: Context, now: Long): List<Event> {
        if (!hasCalendarPermission(context)) return emptyList()
        val begin = now
        val end = now + 24L * 60L * 60L * 1000L
        val uri: Uri = CalendarContract.Instances.CONTENT_URI.buildUpon()
            .appendPath(begin.toString()).appendPath(end.toString()).build()
        val projection = arrayOf(
            CalendarContract.Instances.EVENT_ID,
            CalendarContract.Instances.TITLE,
            CalendarContract.Instances.BEGIN,
            CalendarContract.Instances.END,
            CalendarContract.Instances.EVENT_LOCATION
        )
        val result = ArrayList<Event>()
        var cursor: Cursor? = null
        try {
            cursor = context.contentResolver.query(uri, projection, null, null, CalendarContract.Instances.BEGIN + " ASC")
            cursor?.use { c ->
                val idCol = c.getColumnIndexOrThrow(CalendarContract.Instances.EVENT_ID)
                val titleCol = c.getColumnIndexOrThrow(CalendarContract.Instances.TITLE)
                val beginCol = c.getColumnIndexOrThrow(CalendarContract.Instances.BEGIN)
                val endCol = c.getColumnIndexOrThrow(CalendarContract.Instances.END)
                val locationCol = c.getColumnIndexOrThrow(CalendarContract.Instances.EVENT_LOCATION)
                while (c.moveToNext() && result.size < 20) {
                    val title = c.getString(titleCol)?.trim().orEmpty()
                    val start = c.getLong(beginCol)
                    if (title.isNotBlank() && start >= now) {
                        result.add(Event(c.getLong(idCol), title.take(120), start, c.getLong(endCol),
                            c.getString(locationCol)?.take(120)))
                    }
                }
            }
        } catch (_: SecurityException) {
            return emptyList()
        } catch (_: Exception) {
            return emptyList()
        }
        return result
    }

    private fun todayReminderTitles(context: Context, now: Long): List<String> {
        val prefs = context.getSharedPreferences("chatwork_assistant_tools", Context.MODE_PRIVATE)
        val ids = prefs.getStringSet("reminder_ids", emptySet()).orEmpty()
        val dayEnd = Calendar.getInstance().apply { timeInMillis = now; set(Calendar.HOUR_OF_DAY, 23); set(Calendar.MINUTE, 59); set(Calendar.SECOND, 59) }.timeInMillis
        return ids.mapNotNull { id ->
            val at = prefs.getLong("reminder_at_$id", 0L)
            if (at in now..dayEnd) prefs.getString("reminder_title_$id", null)?.takeIf { it.isNotBlank() } else null
        }.take(10)
    }

    private fun notifyUpcomingEvent(context: Context, event: Event, now: Long) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val key = "event_notified_${event.id}_${event.start}"
        if (prefs.getBoolean(key, false)) return
        val time = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(event.start))
        val prompt = "My calendar event '${event.title}' starts at $time. Help me prepare and suggest a next step. Do not send messages or change calendar events without asking."
        if (postNotification(context, EVENT_ID_BASE + ((event.id * 31L + event.start / 60_000L) % 800_000L).toInt(), "Upcoming: ${event.title}", "Starts at $time. Tap for a preparation suggestion.", prompt)) {
            prefs.edit().putBoolean(key, true).putLong("event_notified_at_${event.id}_${event.start}", now).apply()
        }
    }

    /** User-triggered diagnostic notification; does not enable background awareness. */
    fun sendTestNotification(context: Context): Boolean =
        postNotification(context, 9199, "JARVIS notification test", "ChatWork can post notifications on this device.", 
            "This is a notification test. Tell me whether the alert appeared and whether tapping it opened ChatWork.")

    private fun postNotification(context: Context, id: Int, title: String, body: String, prompt: String): Boolean {
        if (Build.VERSION.SDK_INT >= 33 &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return false
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 24 && !manager.areNotificationsEnabled()) return false
        if (Build.VERSION.SDK_INT >= 26) {
            manager.createNotificationChannel(NotificationChannel(CHANNEL, "JARVIS daily awareness", NotificationManager.IMPORTANCE_DEFAULT)
                .apply { description = "Calendar event alerts and user-approved daily briefings." })
            if (manager.getNotificationChannel(CHANNEL)?.importance == NotificationManager.IMPORTANCE_NONE) return false
        }
        val open = PendingIntent.getActivity(context, id,
            Intent(context, OfflineAiChatActivity::class.java)
                .putExtra(OfflineAiChatActivity.EXTRA_INITIAL_PROMPT, prompt)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val builder = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(context, CHANNEL) else {
            @Suppress("DEPRECATION") Notification.Builder(context)
        }
        return runCatching {
            manager.notify(id, builder.setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle(title).setContentText(body).setStyle(Notification.BigTextStyle().bigText(body))
                .setContentIntent(open).setAutoCancel(true).setOnlyAlertOnce(true).build())
            true
        }.getOrDefault(false)
    }

    private fun isQuietHours(now: Long): Boolean {
        val hour = Calendar.getInstance().apply { timeInMillis = now }.get(Calendar.HOUR_OF_DAY)
        return hour >= QUIET_START || hour < QUIET_END
    }
}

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

/** Selects meaningful task events; heartbeat and planner churn never create alerts. */
object JarvisTaskUpdatePolicy {
    data class Update(val title: String, val message: String)

    fun event(previous: JarvisAgentTaskManager.Task?, current: JarvisAgentTaskManager.Task): Update? {
        if (previous == null || previous.id != current.id) {
            return Update("JARVIS task started", current.request.take(140))
        }
        if (previous.state != current.state) {
            return when (current.state) {
                JarvisAgentTaskManager.State.RUNNING ->
                    Update("JARVIS task resumed", current.request.take(140))
                JarvisAgentTaskManager.State.PAUSED ->
                    Update("JARVIS task paused", current.lastError.ifBlank { "Review the saved progress before resuming." }.take(180))
                JarvisAgentTaskManager.State.COMPLETED ->
                    Update("JARVIS task completed", current.request.take(140))
                JarvisAgentTaskManager.State.FAILED ->
                    Update("JARVIS task needs attention", current.lastError.ifBlank { current.request }.take(180))
                JarvisAgentTaskManager.State.CANCELLED ->
                    Update("JARVIS task cancelled", current.request.take(140))
            }
        }
        val changed = current.steps.indices.firstOrNull { index ->
            previous.steps.getOrNull(index)?.state != current.steps[index].state
        } ?: return null
        val step = current.steps[changed]
        return when (step.state) {
            JarvisAgentTaskManager.StepState.SUCCEEDED ->
                Update("JARVIS progress · ${current.completedSteps}/${current.totalSteps}", step.title.take(140))
            JarvisAgentTaskManager.StepState.FAILED ->
                Update("JARVIS step needs attention", step.result.ifBlank { step.title }.take(180))
            else -> null
        }
    }
}

/** Posts opt-in OS task updates only; this component never accesses the microphone. */
object JarvisTaskUpdateNotifier {
    private const val CHANNEL_ID = "jarvis_task_updates"
    private const val NOTIFICATION_ID = 9033

    fun publish(context: Context, previous: JarvisAgentTaskManager.Task?, current: JarvisAgentTaskManager.Task) {
        val update = JarvisTaskUpdatePolicy.event(previous, current) ?: return
        if (Build.VERSION.SDK_INT >= 33 &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && !manager.areNotificationsEnabled()) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(NotificationChannel(
                CHANNEL_ID, "JARVIS task updates", NotificationManager.IMPORTANCE_DEFAULT
            ).apply { description = "Progress and completion updates for tasks you asked JARVIS to perform." })
            if (manager.getNotificationChannel(CHANNEL_ID)?.importance == NotificationManager.IMPORTANCE_NONE) return
        }
        val open = PendingIntent.getActivity(
            context, NOTIFICATION_ID,
            Intent(context, AssistantToolsActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(context, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(context)
        }.setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(update.title)
            .setContentText(update.message)
            .setStyle(Notification.BigTextStyle().bigText(update.message))
            .setContentIntent(open)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .build()
        manager.notify(NOTIFICATION_ID, notification)
    }
}

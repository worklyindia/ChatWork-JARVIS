package com.worklyindia.aivoice

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import androidx.work.workDataOf

/**
 * Foreground WorkManager execution keeps a Developer Agent task alive when the
 * chat Activity is closed or the user leaves ChatWork. Android force-stop still
 * cancels all app work; no app can run after a force-stop.
 */
class JarvisDeveloperCodingWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val prompt = inputData.getString(KEY_PROMPT)?.trim().orEmpty()
        if (prompt.isBlank()) return Result.failure(workDataOf(KEY_REPORT to "Developer Agent task has no prompt."))
        return try {
            setForeground(createForegroundInfo())
            val prefs = applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            prefs.edit()
                .putBoolean(KEY_RUNNING, true)
                .putBoolean(KEY_STOP_REQUESTED, false)
                .remove(KEY_RESULT)
                .remove(KEY_EVENTS)
                .remove(KEY_TERMINAL)
                .apply()
            val report = JarvisLinuxCodingAgent(
                context = applicationContext,
                confirmation = object : JarvisConfirmationGate {
                    override fun isConfirmed(action: JarvisPlannedAction): Boolean = true
                },
                onProgress = { line ->
                    val safe = line.trim().take(900)
                    if (safe.isNotBlank()) {
                        synchronized(EVENT_LOCK) {
                            val previous = prefs.getString(KEY_EVENTS, "").orEmpty()
                            prefs.edit().putString(KEY_EVENTS, (previous + "\n" + safe).takeLast(18_000)).apply()
                        }
                    }
                },
                onOutput = { chunk ->
                    if (chunk.isNotBlank()) {
                        synchronized(EVENT_LOCK) {
                            val previous = prefs.getString(KEY_TERMINAL, "").orEmpty()
                            prefs.edit().putString(KEY_TERMINAL, (previous + chunk).takeLast(3_500)).apply()
                        }
                    }
                }
            ).run(prompt, cancellation = JarvisAgentCancellation { isStopped })
            val answer = buildString {
                append("Developer Agent · ")
                append(report.outcome.name)
                append("\nVerified actions: ")
                append(report.completedActions)
                append("\n\n")
                append(report.detail)
                if (report.outcome != JarvisAgentOutcome.COMPLETED) {
                    append("\n\nTask is not marked complete because the required verification did not pass.")
                }
            }
            prefs.edit()
                .putBoolean(KEY_RUNNING, false)
                .putString(KEY_RESULT, answer)
                .remove(KEY_ACTIVE_PROMPT)
                .apply()
            JarvisConversationMemory.remember(applicationContext, prompt, answer)
            Result.success(workDataOf(KEY_REPORT to answer))
        } catch (error: Throwable) {
            val cancelled = isStopped || error is InterruptedException
            val answer = if (cancelled) {
                "Task stopped. Verified progress and saved developer-agent history are preserved. The task is not marked complete."
            } else {
                "Developer Agent failed: ${error.message ?: error.javaClass.simpleName}. The task remains incomplete."
            }
            val prefs = applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            prefs.edit()
                .putBoolean(KEY_RUNNING, false)
                .putString(KEY_RESULT, answer)
                .remove(KEY_ACTIVE_PROMPT)
                .apply()
            JarvisConversationMemory.remember(applicationContext, prompt, answer)
            if (cancelled) Result.failure(workDataOf(KEY_REPORT to answer))
            else Result.failure(workDataOf(KEY_REPORT to answer))
        }
    }

    private fun createForegroundInfo(): ForegroundInfo {
        val manager = applicationContext.getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Developer Agent", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "Shows when JARVIS is running a coding task in the background."
                }
            )
        }
        val openChat = PendingIntent.getActivity(
            applicationContext,
            8101,
            Intent(applicationContext, OfflineAiChatActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or if (Build.VERSION.SDK_INT >= 23) PendingIntent.FLAG_IMMUTABLE else 0
        )
        val notification = NotificationCompat.Builder(applicationContext, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle("JARVIS Developer Agent is working")
            .setContentText("Your coding task continues while ChatWork is in the background.")
            .setContentIntent(openChat)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .build()
        return if (Build.VERSION.SDK_INT >= 29) {
            ForegroundInfo(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(NOTIFICATION_ID, notification)
        }
    }

    companion object {
        const val UNIQUE_WORK = "jarvis_developer_coding_task"
        const val TAG = "jarvis_developer_coding"
        const val KEY_PROMPT = "prompt"
        const val KEY_REPORT = "report"
        const val PREFS = "jarvis_developer_agent_history"
        const val KEY_ACTIVE_PROMPT = "active_task_prompt"
        const val KEY_RUNNING = "background_task_running"
        const val KEY_STOP_REQUESTED = "background_task_stop_requested"
        const val KEY_EVENTS = "events"
        const val KEY_TERMINAL = "terminal"
        const val KEY_RESULT = "background_task_result"
        private const val CHANNEL_ID = "jarvis_developer_coding"
        private const val NOTIFICATION_ID = 8101
        private val EVENT_LOCK = Any()
    }
}

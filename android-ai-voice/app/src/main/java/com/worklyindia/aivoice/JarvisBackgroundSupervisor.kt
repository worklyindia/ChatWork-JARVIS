package com.worklyindia.aivoice

import android.content.Context
import android.content.Intent
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.os.Build
import androidx.work.CoroutineWorker
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit

/**
 * Low-frequency task journal supervisor.
 *
 * It never replays phone actions, starts a microphone, or bypasses permissions.
 * A stale RUNNING journal is converted to PAUSED so the foreground agent can
 * re-read the screen and ask the user to resume safely.
 */
class JarvisBackgroundSupervisor(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        return try {
            if (!isEnabled(applicationContext)) return Result.success()
            val task = JarvisAgentTaskManager.current(applicationContext)
            if (task != null) {
                val staleAfterMs = TimeUnit.MINUTES.toMillis(10)
                val stale = System.currentTimeMillis() - task.updatedAt >= staleAfterMs
                if (task.state == JarvisAgentTaskManager.State.RUNNING && stale) {
                    val recovered = JarvisAgentTaskManager.recoverInterruptedIfStale(
                        applicationContext, task.id, task.updatedAt, staleAfterMs
                    )
                    if (recovered != null) {
                        applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                            .edit()
                            .putLong("last_recovered_at", System.currentTimeMillis())
                            .putString("last_recovered_task", recovered.id)
                            .apply()
                    }
                }
            }
            // Re-check the journal after recovery; only opt-in, long-paused tasks can notify.
            JarvisAgentTaskManager.current(applicationContext)?.let { current ->
                JarvisProactiveAwareness.maybeNotifyPausedTask(applicationContext, current)
            }
            // Run daily/event awareness even when there is no active JARVIS task.
            // Calendar access is read-only and only queried after explicit user opt-in + OS permission.
            JarvisDailyAwareness.run(applicationContext)
            Result.success()
        } catch (_: IllegalStateException) {
            Result.retry()
        } catch (_: Exception) {
            Result.retry()
        }
    }


    companion object {
        private const val PREFS = "jarvis_background_supervisor"
        private const val UNIQUE_WORK = "jarvis_task_journal_supervisor"

        private fun preferences(context: Context) =
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

        fun isEnabled(context: Context): Boolean = preferences(context).getBoolean("enabled", true)

        fun ensureScheduled(context: Context) {
            if (isEnabled(context)) enqueuePeriodic(context)
        }

        fun schedule(context: Context) {
            preferences(context).edit().putBoolean("enabled", true).apply()
            enqueuePeriodic(context)
        }

        private fun enqueuePeriodic(context: Context) {
            val constraints = Constraints.Builder()
                .setRequiresBatteryNotLow(true)
                .build()
            val request = PeriodicWorkRequestBuilder<JarvisBackgroundSupervisor>(15, TimeUnit.MINUTES)
                .setInitialDelay(15, TimeUnit.MINUTES)
                .setConstraints(constraints)
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                UNIQUE_WORK,
                ExistingPeriodicWorkPolicy.KEEP,
                request
            )
        }

        fun stop(context: Context) {
            preferences(context).edit().putBoolean("enabled", false).apply()
            WorkManager.getInstance(context).cancelUniqueWork(UNIQUE_WORK)
        }
    }
}

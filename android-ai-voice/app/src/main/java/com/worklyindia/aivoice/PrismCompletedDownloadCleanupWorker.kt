package com.worklyindia.aivoice

import android.content.Context
import android.net.Uri
import androidx.work.Worker
import androidx.work.WorkerParameters
import androidx.work.WorkManager
import androidx.work.WorkInfo
import java.util.concurrent.TimeUnit

/**
 * Opt-in retention cleanup. Only removes files whose WorkManager record is
 * SUCCEEDED and whose persisted content URI can be deleted by Android.
 */
class PrismCompletedDownloadCleanupWorker(
    context: Context,
    params: WorkerParameters
) : Worker(context, params) {

    override fun doWork(): Result {
        val prefs = applicationContext.getSharedPreferences("chatwork_prism_downloads", Context.MODE_PRIVATE)
        if (!prefs.getBoolean("auto_cleanup_30d", false)) return Result.success()

        val cutoff = System.currentTimeMillis() - TimeUnit.DAYS.toMillis(30)
        val database = PrismDownloadDatabase(applicationContext)
        val manager = WorkManager.getInstance(applicationContext)
        try {
            database.loadAll().forEach { item ->
                if (isStopped) return Result.retry()
                val states = runCatching {
                    manager.getWorkInfosForUniqueWork("chatwork_prism_" + item.id).get(20, TimeUnit.SECONDS)
                }.getOrNull() ?: return@forEach
                val completed = states.firstOrNull { it.state == WorkInfo.State.SUCCEEDED } ?: return@forEach
                val completedAt = completed.outputData.getLong("completed_at", 0L)
                if (!PrismDownloadPolicy.isCompletedDownloadExpired(completedAt, cutoff)) return@forEach
                val location = completed.outputData.getString("location").orEmpty()
                val uri = runCatching { Uri.parse(location) }.getOrNull()
                    ?.takeIf { it.scheme.equals("content", true) } ?: return@forEach
                val deleted = runCatching {
                    applicationContext.contentResolver.delete(uri, null, null)
                }.getOrDefault(0)
                if (deleted > 0) database.delete(item.id)
            }
            return Result.success()
        } catch (_: Throwable) {
            return Result.retry()
        } finally {
            database.close()
        }
    }
}

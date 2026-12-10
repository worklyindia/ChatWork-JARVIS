package com.worklyindia.aivoice

import android.content.Context
import androidx.work.Worker
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit

/**
 * Opt-in Prism-style retention cleanup. Removes old completed queue entries
 * after 30 days while preserving the downloaded files on device.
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
        try {
            database.loadAll().forEach { item ->
                if (isStopped) return Result.retry()
                val completedAt = database.completedAt(item.id) ?: return@forEach
                if (!PrismDownloadPolicy.shouldAutoRemoveCompletedDownload(completedAt, cutoff, item.keepInList)) return@forEach
                // Match Prism retention: remove the completed row, but leave the saved file untouched.
                database.delete(item.id)
            }
            return Result.success()
        } catch (_: Throwable) {
            return Result.retry()
        } finally {
            database.close()
        }
    }
}

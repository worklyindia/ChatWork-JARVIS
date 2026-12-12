package com.worklyindia.aivoice

import android.content.Context
import android.net.Uri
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
                val completion = database.completedDownload(item.id) ?: return@forEach
                if (!PrismDownloadPolicy.shouldAutoRemoveCompletedDownload(completion.first, cutoff, item.keepInList)) return@forEach
                // Delete only the exact MediaStore/SAF URI recorded after successful publication.
                val savedUri = runCatching { Uri.parse(completion.second) }.getOrNull() ?: return@forEach
                if (savedUri.scheme != "content") return@forEach
                val deleted = runCatching {
                    applicationContext.contentResolver.delete(savedUri, null, null)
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

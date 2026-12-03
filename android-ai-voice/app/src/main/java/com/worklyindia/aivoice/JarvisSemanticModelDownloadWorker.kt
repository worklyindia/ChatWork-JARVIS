package com.worklyindia.aivoice

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Explicitly enqueued, cellular-network-only model install with SHA-256 checks and a visible progress notification. */
class JarvisSemanticModelDownloadWorker(
    context: Context,
    parameters: WorkerParameters
) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        try {
            setForeground(downloadForegroundInfo())
            val connectivity = applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            val cellularNetwork = connectivity.allNetworks.firstOrNull { network ->
                val capabilities = connectivity.getNetworkCapabilities(network)
                capabilities != null &&
                    capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) &&
                    capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            } ?: return@withContext Result.retry() // Keep waiting; do not fall back to Wi-Fi or fail the queued download.
            setProgress(workDataOf("progress" to 0, "stage" to "Downloading multilingual semantic model over cellular data"))
            JarvisSemanticModelManager.downloadAssets(applicationContext, cellularNetwork) { percent ->
                setProgressAsync(workDataOf("progress" to percent, "stage" to "Downloading and verifying model"))
            }
            setProgress(workDataOf("progress" to 100, "stage" to "Model verified"))
            val installed = JarvisSemanticModelManager.isInstalled(applicationContext)
            if (installed) JarvisSemanticIndexWorker.enqueue(applicationContext)
            Result.success(workDataOf("installed" to installed))
        } catch (error: SecurityException) {
            Result.failure(workDataOf("error" to "Storage permission or app storage unavailable."))
        } catch (error: Exception) {
            if (runAttemptCount < 3) Result.retry()
            else Result.failure(workDataOf("error" to (error.message ?: "Semantic model download failed").take(300)))
        }
    }


    private fun downloadForegroundInfo(): ForegroundInfo {
        val channelId = "jarvis_semantic_model_download"
        val manager = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(NotificationChannel(channelId, "JARVIS model downloads", NotificationManager.IMPORTANCE_LOW))
        }
        val notification = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(applicationContext, channelId)
                .setContentTitle("JARVIS Semantic Memory")
                .setContentText("Downloading multilingual model over mobile data only")
                .setSmallIcon(android.R.drawable.stat_sys_download)
                .setOngoing(true)
                .build()
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(applicationContext)
                .setContentTitle("JARVIS Semantic Memory")
                .setContentText("Downloading multilingual model over mobile data only")
                .setSmallIcon(android.R.drawable.stat_sys_download)
                .setOngoing(true)
                .build()
        }
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0
        return ForegroundInfo(9021, notification, type)
    }

    companion object {
        private const val UNIQUE_WORK = "jarvis_semantic_e5_model_download"

        fun enqueue(context: Context) {
            // WorkManager wakes on connectivity; the worker binds every HTTP
            // request to an actual cellular Network, never the default Wi-Fi route.
            val request = OneTimeWorkRequestBuilder<JarvisSemanticModelDownloadWorker>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setInputData(workDataOf("model" to "intfloat/multilingual-e5-small"))
                .build()
            // Replace a previously queued request so the newly selected network policy takes effect.
            WorkManager.getInstance(context).enqueueUniqueWork(UNIQUE_WORK, ExistingWorkPolicy.REPLACE, request)
        }
    }
}

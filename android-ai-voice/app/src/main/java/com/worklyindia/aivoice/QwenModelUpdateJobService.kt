package com.worklyindia.aivoice

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.util.Log
import java.util.concurrent.TimeUnit

/** Daily update metadata check; actual model transfers are constrained to cellular mobile data. */
class QwenModelUpdateJobService : JobService() {
    @Volatile private var worker: Thread? = null

    override fun onStartJob(params: JobParameters): Boolean {
        worker = Thread({
            try {
                val queued = QwenModelManager(this).checkAndQueueUpdates()
                Log.i("JARVISModelUpdate", "Scheduled update check completed: " + queued.joinToString())
            } catch (error: Exception) {
                Log.w("JARVISModelUpdate", "Scheduled model update check failed safely.", error)
            } finally {
                jobFinished(params, false)
            }
        }, "jarvis-model-update").also { it.start() }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        worker?.interrupt()
        worker = null
        return true
    }

    companion object {
        private const val JOB_ID = 73041

        fun schedule(context: Context) {
            val scheduler = context.getSystemService(Context.JOB_SCHEDULER_SERVICE) as JobScheduler
            val pending = scheduler.getPendingJob(JOB_ID)
            if (pending?.networkType == JobInfo.NETWORK_TYPE_ANY) return
            // Replace older Wi-Fi/unmetered-only scheduling so update checks can enqueue
            // cellular-only DownloadManager requests and wait safely for mobile data.
            scheduler.cancel(JOB_ID)
            val info = JobInfo.Builder(JOB_ID, ComponentName(context, QwenModelUpdateJobService::class.java))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setPersisted(true)
                .setPeriodic(TimeUnit.HOURS.toMillis(24))
                .build()
            val result = scheduler.schedule(info)
            if (result != JobScheduler.RESULT_SUCCESS) {
                Log.w("JARVISModelUpdate", "Could not schedule the daily model update check.")
            }
        }
    }
}

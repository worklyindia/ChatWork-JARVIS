package com.worklyindia.aivoice

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import com.google.android.gms.location.ActivityRecognitionResult
import com.google.android.gms.location.DetectedActivity

/** Stores only the latest coarse activity classification; no route or location history is recorded. */
class JarvisActivityRecognitionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val result = runCatching {
            if (ActivityRecognitionResult.hasResult(intent)) ActivityRecognitionResult.extractResult(intent) else null
        }.getOrNull() ?: return
        val activity = result.mostProbableActivity ?: return
        val label = when (activity.type) {
            DetectedActivity.IN_VEHICLE -> "in a vehicle"
            DetectedActivity.ON_BICYCLE -> "cycling"
            DetectedActivity.ON_FOOT -> "on foot"
            DetectedActivity.WALKING -> "walking"
            DetectedActivity.RUNNING -> "running"
            DetectedActivity.STILL -> "stationary (standing/sitting cannot be distinguished)"
            DetectedActivity.TILTING -> "device movement detected"
            else -> "unknown"
        }
        context.getSharedPreferences("jarvis_live_activity", Context.MODE_PRIVATE).edit()
            .putString("activity_label", label)
            .putInt("activity_confidence", activity.confidence)
            .putLong("activity_timestamp", SystemClock.elapsedRealtime())
            .apply()
    }
}

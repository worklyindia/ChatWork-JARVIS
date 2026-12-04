package com.worklyindia.aivoice

import android.app.Activity
import android.app.Application
import android.os.Bundle
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import java.util.WeakHashMap

/**
 * Applies the same visible status/navigation bars and safe content insets to
 * every ChatWork Activity, including screens added in future updates.
 */
class ChatWorkApplication : Application(), Application.ActivityLifecycleCallbacks {
    private val animatedActivities = WeakHashMap<Activity, Boolean>()
    override fun onCreate() {
        super.onCreate()
        registerActivityLifecycleCallbacks(this)
        // Keep model release checks scheduled; model transfers themselves are cellular-only.
        runCatching { QwenModelUpdateJobService.schedule(this) }
        // Journal supervision is deferred, battery-aware WorkManager work; it never
        // restarts microphone capture or replays a pending phone action.
        runCatching { JarvisBackgroundSupervisor.ensureScheduled(this) }
        // A process restart must never leave a stale RUNNING task that looks active.
        // Keep its last in-flight step for review; do not automatically replay phone actions.
        runCatching { JarvisAgentTaskManager.recoverInterrupted(this) }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= TRIM_MEMORY_RUNNING_LOW) JarvisSemanticRuntime.close()
    }

    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {
        ChatWorkTheme.applyWindow(activity)
    }

    override fun onActivityStarted(activity: Activity) = Unit
    override fun onActivityResumed(activity: Activity) {
        ChatWorkTheme.applyContentInsets(activity)
        // Re-apply shared controls after each screen has inflated its native views.
        // Compose-first Home/Chat and separately polished Settings/API screens are excluded.
        activity.window.decorView.post {
            JarvisUiStyle.applyReferenceControls(activity)
            val root = activity.window.decorView
            if (activity.javaClass.simpleName !in setOf("MainActivity", "OfflineAiChatActivity") &&
                animatedActivities.put(activity, true) == null
            ) {
                root.alpha = 0f
                root.translationY = 8f * activity.resources.displayMetrics.density
                root.animate().alpha(1f).translationY(0f).setDuration(170L).start()
            }
        }
        // When Android/ an OEM reclaims the process, report the last durable
        // JARVIS stage and make one rate-limited restart attempt while the app
        // is visibly foregrounded (the safe window for a microphone FGS start).
        JarvisCrashBreadcrumbs.reportIfUnclean(activity)
        val config = runCatching { JarvisSettingsStore.read(activity) }.getOrNull() ?: return
        if (!config.active || WakeWordAssistantService.isRunning) return
        if (activity.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return
        val recovery = activity.getSharedPreferences("jarvis_service_recovery", Activity.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        if (now - recovery.getLong("last_attempt_at", 0L) < 30_000L) return
        recovery.edit().putLong("last_attempt_at", now).apply()
        runCatching {
            val service = Intent(activity, WakeWordAssistantService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) activity.startForegroundService(service)
            else activity.startService(service)
        }
    }
    override fun onActivityPaused(activity: Activity) = Unit
    override fun onActivityStopped(activity: Activity) = Unit
    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
    override fun onActivityDestroyed(activity: Activity) = Unit
}

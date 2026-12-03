package com.worklyindia.aivoice

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper

/**
 * User-started foreground runtime for one bounded JARVIS phone task.
 * It keeps the process foreground while a task is actively running, exposes
 * an explicit Stop action, and exits when the durable task pauses or completes.
 * It never starts the microphone or runs tasks without a user request.
 */
class JarvisTaskForegroundService : Service() {
    private val handler = Handler(Looper.getMainLooper())
    private val monitor = object : Runnable {
        override fun run() {
            val task = runCatching { JarvisAgentTaskManager.current(this@JarvisTaskForegroundService) }.getOrNull()
            when (task?.state) {
                JarvisAgentTaskManager.State.RUNNING -> {
                    updateNotification("Working on: ${task.request.take(90)}")
                    handler.postDelayed(this, MONITOR_INTERVAL_MS)
                }
                else -> stopRuntime()
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        createChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            JarvisAgentTaskManager.cancel(this)
            stopRuntime()
            return START_NOT_STICKY
        }
        startForeground(NOTIFICATION_ID, buildNotification("Starting the requested task…"))
        handler.removeCallbacks(monitor)
        handler.postDelayed(monitor, INITIAL_CHECK_DELAY_MS)
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        handler.removeCallbacks(monitor)
        super.onDestroy()
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "JARVIS active tasks", NotificationManager.IMPORTANCE_LOW)
            )
        }
    }

    private fun buildNotification(message: String): Notification {
        val stopIntent = Intent(this, JarvisTaskForegroundService::class.java).setAction(ACTION_STOP)
        val stopPending = PendingIntent.getService(
            this, 8401, stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val openIntent = Intent(this, ChatWorkAgentActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val openPending = PendingIntent.getActivity(
            this, 8402, openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        return builder
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("JARVIS task running")
            .setContentText(message)
            .setContentIntent(openPending)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(android.graphics.drawable.Icon.createWithResource(this, android.R.drawable.ic_media_pause), "Stop task", stopPending).build())
            .build()
    }

    private fun updateNotification(message: String) {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.notify(NOTIFICATION_ID, buildNotification(message))
    }

    private fun stopRuntime() {
        handler.removeCallbacks(monitor)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) stopForeground(STOP_FOREGROUND_REMOVE)
        else {
            @Suppress("DEPRECATION")
            stopForeground(true)
        }
        stopSelf()
    }

    companion object {
        private const val CHANNEL_ID = "jarvis_active_task_runtime"
        private const val NOTIFICATION_ID = 8401
        private const val ACTION_STOP = "com.worklyindia.aivoice.JARVIS_STOP_ACTIVE_TASK"
        private const val INITIAL_CHECK_DELAY_MS = 3_000L
        private const val MONITOR_INTERVAL_MS = 2_000L

        fun start(context: Context) {
            val intent = Intent(context, JarvisTaskForegroundService::class.java)
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) context.startForegroundService(intent)
                else context.startService(intent)
            }
        }
    }
}

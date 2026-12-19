package com.worklyindia.aivoice

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.Ringtone
import android.media.RingtoneManager
import android.os.BatteryManager
import android.os.Build
import android.os.IBinder
import android.os.Handler
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import java.util.concurrent.atomic.AtomicBoolean

class ChatWorkChargingMonitorService : Service() {
    private val edgeHandler = Handler(Looper.getMainLooper())
    private var batteryReceiverRegistered = false
    private var alertRingtone: Ringtone? = null
    private var chargingStartPlayer: MediaPlayer? = null
    private var chargingStoppedPlayer: MediaPlayer? = null
    private var fullChargeVoicePlayer: MediaPlayer? = null
    @Volatile private var serviceDestroyed = false

    private val batteryReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == Intent.ACTION_BATTERY_CHANGED) handleBatteryChanged(intent)
        }
    }

    override fun onCreate() {
        super.onCreate()
        createChannels()
        // Foreground promotion happens in onStartCommand only after checking
        // the user's Charging Monitor master switch.
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Always allow the explicit stop action. Any other start is rejected
        // while the master switch is OFF, including boot and charger broadcasts.
        if (intent?.action != ACTION_STOP && !getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_MONITOR_ENABLED, true)) {
            // If an OS receiver used startForegroundService while disabled, satisfy
            // Android's foreground-start deadline and immediately remove the entry.
            startForeground(MONITOR_NOTIFICATION_ID, buildMonitorNotification())
            stopForeground(STOP_FOREGROUND_REMOVE)
            getSystemService(NotificationManager::class.java).apply {
                cancel(MONITOR_NOTIFICATION_ID)
                cancel(ALERT_NOTIFICATION_ID)
                cancel(PROTECTION_NOTIFICATION_ID)
            }
            stopSelf()
            return START_NOT_STICKY
        }
        if (intent?.action != ACTION_STOP) {
            startForeground(MONITOR_NOTIFICATION_ID, buildMonitorNotification())
        }
        when (intent?.action) {
            ACTION_RESTORE_MONITOR_NOTIFICATION -> {
                // Android/OEM notification shades may allow a foreground-service
                // notification to be swiped away. Re-promote it immediately.
                startForeground(MONITOR_NOTIFICATION_ID, buildMonitorNotification())
                registerBatteryReceiver()
                resumeAlarmIfNeeded()
                readCurrentBatteryState()
                return START_STICKY
            }
            ACTION_STOP -> {
                sendBroadcast(Intent(ChatWorkChargingCompleteActivity.ACTION_CLOSE_ON_UNPLUG).setPackage(packageName))
                stopChargingStartPlayback()
                stopFullChargeVoice()
                stopAlertAlarm()
                getSystemService(NotificationManager::class.java).apply {
                    cancel(MONITOR_NOTIFICATION_ID)
                    cancel(ALERT_NOTIFICATION_ID)
                    cancel(PROTECTION_NOTIFICATION_ID)
                }
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_POWER_CONNECTED -> {
                stopChargingStoppedPlayback()
                val prefs = getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                // Some Android/OEM builds deliver POWER_CONNECTED more than once
                // for a single cable insertion. A persisted active-session guard
                // prevents a second event from re-arming and replaying the same clip.
                if (prefs.getBoolean(KEY_CHARGING_SESSION_ACTIVE, false) &&
                    (prefs.getBoolean(KEY_STARTED_ANNOUNCED, false) ||
                        prefs.getBoolean(KEY_START_ANNOUNCEMENT_PENDING, false))
                ) {
                    android.util.Log.i(TAG, "Ignoring duplicate charger-connected event for the active charge session")
                    registerBatteryReceiver()
                    readCurrentBatteryState()
                    return START_STICKY
                }
                // Arm the start clip exactly once per physical plug-in edge.
                // The receiver passes this explicit action so it cannot race
                // the sticky BATTERY_CHANGED snapshot during service startup.
                // POWER_CONNECTED is a fresh physical edge. Always re-arm the
                // session, even if an earlier disconnect write was interrupted.
                stopFullChargeVoice()
                stopAlertAlarm()
                prefs.edit()
                    .putBoolean(KEY_CHARGING_SESSION_ACTIVE, true)
                    .putBoolean(KEY_STARTED_ANNOUNCED, false)
                    .putBoolean(KEY_START_ANNOUNCEMENT_PENDING, true)
                    .putBoolean(KEY_ALERTED, false)
                    .putBoolean(KEY_ACKNOWLEDGED, false)
                    // Reset the one-shot unplug guard for this new physical session.
                    .putBoolean(KEY_DISCONNECT_ANNOUNCED, false)
                    .putBoolean(KEY_LAST_CHARGING_STATE, false)
                    .commit()
                getSystemService(NotificationManager::class.java).cancel(ALERT_NOTIFICATION_ID)
                registerBatteryReceiver()
                readCurrentBatteryState()
                // POWER_CONNECTED is authoritative even if Android's sticky
                // battery snapshot still says "not charging". Read the live
                // capacity and play the pending start clip immediately below 100%.
                edgeHandler.postDelayed({
                    if (!serviceDestroyed && isCurrentlyPlugged()) {
                        val connectedPercent = getCurrentBatteryPercent()
                        if (connectedPercent in 0..99) playChargingStartAnnouncementOnce(connectedPercent)
                    } else {
                        android.util.Log.i(TAG, "Ignoring stale charger-connected edge; device is no longer plugged in")
                    }
                }, 900L)
                return START_STICKY
            }
            ACTION_POWER_DISCONNECTED -> {
                // Verify the settled cable state before selecting the unplug voice.
                edgeHandler.postDelayed({
                    if (!serviceDestroyed && !isCurrentlyPlugged()) {
                        sendBroadcast(Intent(ChatWorkChargingCompleteActivity.ACTION_CLOSE_ON_UNPLUG).setPackage(packageName))
                        stopChargingStartPlayback()
                        stopFullChargeVoice()
                        stopAlertAlarm()
                        getSystemService(NotificationManager::class.java).cancel(ALERT_NOTIFICATION_ID)
                        val unplugPercent = getCurrentBatteryPercent()
                        playChargingStoppedAnnouncementOnce(unplugPercent)
                        resetChargeCycleAndStopAlert()
                        startForeground(MONITOR_NOTIFICATION_ID, buildMonitorNotification(unplugPercent, false))
                        registerBatteryReceiver(processSticky = false)
                    } else {
                        android.util.Log.i(TAG, "Ignoring stale charger-disconnected edge; device is still plugged in")
                    }
                }, 900L)
                return START_STICKY
            }
            ACTION_SETTINGS_CHANGED -> {
                applyAudioPreferences()
                registerBatteryReceiver()
                resumeAlarmIfNeeded()
                readCurrentBatteryState()
                startForeground(MONITOR_NOTIFICATION_ID, buildMonitorNotification())
                return START_STICKY
            }
            ACTION_ACKNOWLEDGE -> {
                acknowledgeAlert()
                return START_STICKY
            }
        }
        registerBatteryReceiver()
        resumeAlarmIfNeeded()
        readCurrentBatteryState()
        return START_STICKY
    }

    private fun registerBatteryReceiver(processSticky: Boolean = true) {
        if (batteryReceiverRegistered) return
        val filter = IntentFilter(Intent.ACTION_BATTERY_CHANGED)
        val sticky = if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(batteryReceiver, filter, Context.RECEIVER_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            registerReceiver(batteryReceiver, filter)
        }
        batteryReceiverRegistered = true
        if (processSticky) sticky?.let(::handleBatteryChanged)
    }

    private fun readCurrentBatteryState() {
        val sticky = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        sticky?.let(::handleBatteryChanged)
    }

    private fun handleBatteryChanged(intent: Intent) {
        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
        val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        val percent = if (level >= 0) (level * 100 / scale) else -1
        val plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
        val charging = plugged && status != BatteryManager.BATTERY_STATUS_DISCHARGING

        // Keep the ongoing foreground notification current for the lock screen
        // and notification shade, even while the app UI is closed.
        // Refresh the foreground-service notification itself on every battery
        // broadcast. This is more reliable than notify() alone across OEM skins.
        val monitorNotification = buildMonitorNotification(percent, charging)
        // Keep the service in the foreground regardless of full-screen-intent
        // permission. FSI access is checked only when posting the 100% alert.
        startForeground(MONITOR_NOTIFICATION_ID, monitorNotification)

        // Record a live session from battery state too. This covers devices
        // that deliver a sticky charging snapshot before/without a plug edge.
        val prefs = getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val wasCharging = prefs.getBoolean(KEY_LAST_CHARGING_STATE, false)
        if (charging) {
            prefs.edit()
                .putBoolean(KEY_CHARGING_SESSION_ACTIVE, true)
                .putBoolean(KEY_LAST_CHARGING_STATE, true)
                .apply()
            if (!wasCharging) {
                prefs.edit().putBoolean(KEY_DISCONNECT_ANNOUNCED, false).apply()
            }
        } else {
            // Fallback for devices/OEM builds that omit or delay the manifest
            // POWER_DISCONNECTED broadcast: detect the live charging -> unplugged
            // transition from ACTION_BATTERY_CHANGED, dismiss the full-charge UI,
            // and stop the alarm/voice as well as the alert notification.
            if (wasCharging) {
                // Some Android 16/OEM builds omit ACTION_POWER_DISCONNECTED.
                // Confirm the physical cable state after the broadcast settles,
                // then use the same one-shot playback guard as the explicit edge.
                edgeHandler.postDelayed({
                    if (!serviceDestroyed && !isCurrentlyPlugged()) {
                        sendBroadcast(Intent(ChatWorkChargingCompleteActivity.ACTION_CLOSE_ON_UNPLUG).setPackage(packageName))
                        stopChargingStartPlayback()
                        stopFullChargeVoice()
                        stopAlertAlarm()
                        getSystemService(NotificationManager::class.java).cancel(ALERT_NOTIFICATION_ID)
                        val unplugPercent = getCurrentBatteryPercent()
                        playChargingStoppedAnnouncementOnce(unplugPercent)
                        resetChargeCycleAndStopAlert()
                        startForeground(MONITOR_NOTIFICATION_ID, buildMonitorNotification(unplugPercent, false))
                    }
                }, 900L)
            } else {
                prefs.edit().putBoolean(KEY_LAST_CHARGING_STATE, false).apply()
            }
        }

        // A charger connected at 100% (or Android's FULL status) must not
        // trigger the charging-start voice. Consume the pending announcement
        // so a later battery snapshot cannot play it unexpectedly.
        if (charging && (percent >= 100 || status == BatteryManager.BATTERY_STATUS_FULL)) {
            getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putBoolean(KEY_START_ANNOUNCEMENT_PENDING, false)
                .apply()
        }
        if (charging && (percent >= 100 || status == BatteryManager.BATTERY_STATUS_FULL)) {
            showChargeCompleteAlert()
        }
        // Do not reset the charge cycle from a possibly stale BATTERY_CHANGED
        // snapshot. ACTION_POWER_DISCONNECTED is the authoritative unplug edge.
    }

    private fun resetChargeCycleAndStopAlert() {
        stopAlertAlarm()
        stopFullChargeVoice()
        stopChargingStartPlayback()
        getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_ALERTED, false)
            .putBoolean(KEY_ACKNOWLEDGED, false)
            // A new plug-in after this unplug is a fresh charging session.
            .putBoolean(KEY_CHARGING_SESSION_ACTIVE, false)
            .putBoolean(KEY_STARTED_ANNOUNCED, false)
            .putBoolean(KEY_START_ANNOUNCEMENT_PENDING, false)
            .putBoolean(KEY_LAST_CHARGING_STATE, false)
            .apply()
        getSystemService(NotificationManager::class.java).cancel(ALERT_NOTIFICATION_ID)
    }

    /**
     * Plays the bundled charging-start MP3 directly. No device TTS engine,
     * language pack, or network connection is required.
     */
    private fun playChargingStartAnnouncementOnce(percent: Int) {
        // Defense in depth: never start the charging voice at 100% or when
        // Android reports FULL, even if another caller reaches this method.
        if (percent !in 0..99) {
            android.util.Log.i(TAG, "Charging-start audio skipped: battery=$percent%")
            getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putBoolean(KEY_START_ANNOUNCEMENT_PENDING, false)
                .apply()
            return
        }
        val prefs = getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (!isSoundEnabled(KEY_START_ALERT_ENABLED)) {
            prefs.edit().putBoolean(KEY_STARTED_ANNOUNCED, true)
                .putBoolean(KEY_START_ANNOUNCEMENT_PENDING, false).apply()
            return
        }
        if (!prefs.getBoolean(KEY_START_ANNOUNCEMENT_PENDING, false) ||
            prefs.getBoolean(KEY_STARTED_ANNOUNCED, false) ||
            chargingStartPlayer != null
        ) return
        // The persisted per-session guard protects across service restarts; this
        // process-wide gate also prevents overlapping MediaPlayers from duplicate
        // OEM broadcasts or re-entrant start callbacks.
        if (!START_AUDIO_ACTIVE.compareAndSet(false, true)) {
            android.util.Log.w(TAG, "Duplicate charging-start playback request suppressed")
            return
        }

        // Enforce a single audible charging alert even if an OEM delivers
        // overlapping power/battery events around the same physical edge.
        stopChargingStoppedPlayback()
        stopFullChargeVoice()
        stopAlertAlarm()

        runCatching {
            val player = MediaPlayer.create(applicationContext, R.raw.charging_connected, AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build(), 0)
                ?: throw IllegalStateException("Could not load bundled charging-connected audio")
            chargingStartPlayer = player
            player.setOnCompletionListener { completed ->
                android.util.Log.i(TAG, "Bundled charging-connected audio completed")
                completed.release()
                if (chargingStartPlayer === completed) chargingStartPlayer = null
                START_AUDIO_ACTIVE.set(false)
            }
            player.setOnErrorListener { failed, what, extra ->
                android.util.Log.e(TAG, "Bundled charging-connected audio failed: what=$what extra=$extra")
                ChatWorkChargingReporter.capture(applicationContext, "charging_audio", "error", "MediaPlayerError", "Charging-connected MP3 failed: what=$what extra=$extra", source = "charging_connected.mp3")
                prefs.edit()
                    .putBoolean(KEY_STARTED_ANNOUNCED, false)
                    .putBoolean(KEY_START_ANNOUNCEMENT_PENDING, true)
                    .apply()
                START_AUDIO_ACTIVE.set(false)
                failed.release()
                if (chargingStartPlayer === failed) chargingStartPlayer = null
                true
            }
            // Persist the per-charge-cycle guard before playback starts. If Android
            // restarts the service while the clip is playing, it cannot replay it.
            if (!prefs.edit()
                    .putBoolean(KEY_STARTED_ANNOUNCED, true)
                    .putBoolean(KEY_START_ANNOUNCEMENT_PENDING, false)
                    .commit()
            ) {
                throw IllegalStateException("Could not persist charging-start playback guard")
            }
            player.start()
            android.util.Log.i(TAG, "Bundled charging-start MP3 playback started")
        }.onFailure { error ->
            android.util.Log.e(TAG, "Could not play bundled charging-start MP3", error)
            ChatWorkChargingReporter.capture(applicationContext, "charging_audio", "error", error, source = "charging_connected.mp3")
            prefs.edit()
                .putBoolean(KEY_STARTED_ANNOUNCED, false)
                .putBoolean(KEY_START_ANNOUNCEMENT_PENDING, true)
                .apply()
            START_AUDIO_ACTIVE.set(false)
            stopChargingStartPlayback()
        }
    }

    private fun stopChargingStartPlayback() {
        runCatching { chargingStartPlayer?.stop() }
        runCatching { chargingStartPlayer?.release() }
        chargingStartPlayer = null
        START_AUDIO_ACTIVE.set(false)
    }

    private fun showChargeCompleteAlert() {
        val prefs = getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.getBoolean(KEY_ALERTED, false)) return
        // OFF means no 100% screen, alert notification, alarm or voice.
        if (!prefs.getBoolean(KEY_FULL_ALERT_ENABLED, true)) {
            prefs.edit().putBoolean(KEY_ALERTED, true).putBoolean(KEY_ACKNOWLEDGED, true).apply()
            sendBroadcast(Intent(ChatWorkChargingCompleteActivity.ACTION_CLOSE_ON_UNPLUG).setPackage(packageName))
            getSystemService(NotificationManager::class.java).cancel(ALERT_NOTIFICATION_ID)
            return
        }

        val notificationManager = getSystemService(NotificationManager::class.java)
        val notificationsEnabled = NotificationManagerCompat.from(this).areNotificationsEnabled()
        val channelEnabled = Build.VERSION.SDK_INT < Build.VERSION_CODES.O ||
            notificationManager.getNotificationChannel(ALERT_CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE

        if (!notificationsEnabled) {
            android.util.Log.w(TAG, "Full-charge notification unavailable: app notifications are disabled; alarm will still be attempted")
        } else if (!channelEnabled) {
            android.util.Log.w(TAG, "Full-charge notification unavailable: battery alert channel is disabled; alarm will still be attempted")
        } else {
            val openIntent = Intent(this, ChatWorkChargingCompleteActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            }
            val alertActivityPendingIntent = PendingIntent.getActivity(
                this, ALERT_REQUEST_CODE, openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val stopIntent = Intent(this, ChatWorkChargingPowerReceiver::class.java).apply {
                action = ChatWorkChargingPowerReceiver.ACTION_ACK_CHARGING_ALERT
            }
            val stopPendingIntent = PendingIntent.getBroadcast(
                this, STOP_ALERT_REQUEST_CODE, stopIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val notificationBuilder = NotificationCompat.Builder(this, ALERT_CHANNEL)
                .setSmallIcon(R.drawable.ic_chatwork_notification)
                .setContentTitle("100% BATTERY")
                .setContentText("Your battery is fully charged!")
                .setCategory(NotificationCompat.CATEGORY_ALARM)
                .setPriority(NotificationCompat.PRIORITY_MAX)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setContentIntent(alertActivityPendingIntent)
                .addAction(R.drawable.ic_chatwork_notification, "OK, GOT IT", stopPendingIntent)
                .setAutoCancel(false)
                .setOngoing(true)

            if (Build.VERSION.SDK_INT < 34 || notificationManager.canUseFullScreenIntent()) {
                notificationBuilder.setFullScreenIntent(alertActivityPendingIntent, true)
            } else {
                android.util.Log.w(TAG, "Full-screen access is off; Android will show the regular battery notification")
            }

            runCatching {
                notificationManager.notify(ALERT_NOTIFICATION_ID, notificationBuilder.build())
            }.onFailure {
                android.util.Log.e(TAG, "Could not post full-charge notification", it)
            }
        }

        // The full-charge notification/screen remains available even when its sound is disabled.
        prefs.edit().putBoolean(KEY_ALERTED, true).putBoolean(KEY_ACKNOWLEDGED, false).apply()
        if (isSoundEnabled(KEY_FULL_ALERT_ENABLED)) {
            // Keep one audible source only. The bundled full-charge voice is
            // the alert sound; do not layer the device alarm ringtone over it.
            stopChargingStartPlayback()
            stopChargingStoppedPlayback()
            startFullChargeVoice()
        }
    }

    /** Repeats the bundled 100% voice together with the device alarm until stopped. */
    private fun startFullChargeVoice() {
        if (!isSoundEnabled(KEY_FULL_ALERT_ENABLED)) return
        if (fullChargeVoicePlayer?.isPlaying == true) return
        stopFullChargeVoice()
        runCatching {
            val player = MediaPlayer.create(applicationContext, R.raw.battery_fully_charged, AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build(), 0)
                ?: throw IllegalStateException("Could not load bundled full-charge audio")
            fullChargeVoicePlayer = player
            player.isLooping = true
            player.setOnErrorListener { failed, what, extra ->
                android.util.Log.e(TAG, "Full-charge voice failed: what=$what extra=$extra")
                ChatWorkChargingReporter.capture(applicationContext, "charging_audio", "error", "MediaPlayerError", "Full-charge voice failed: what=$what extra=$extra", source = "battery_fully_charged.mp3")
                failed.release()
                if (fullChargeVoicePlayer === failed) fullChargeVoicePlayer = null
                true
            }
            player.start()
            android.util.Log.i(TAG, "Full-charge voice loop started")
        }.onFailure { error ->
            android.util.Log.e(TAG, "Could not play full-charge voice", error)
            ChatWorkChargingReporter.capture(applicationContext, "charging_audio", "error", error, source = "battery_fully_charged.mp3")
            stopFullChargeVoice()
        }
    }

    private fun stopFullChargeVoice() {
        runCatching { fullChargeVoicePlayer?.stop() }
        runCatching { fullChargeVoicePlayer?.release() }
        fullChargeVoicePlayer = null
    }

    private fun stopChargingStoppedPlayback() {
        runCatching { chargingStoppedPlayer?.stop() }
        runCatching { chargingStoppedPlayer?.release() }
        chargingStoppedPlayer = null
    }

    /** Reads the current battery percentage at the physical unplug edge. Unknown stays silent. */
    /** Confirms physical cable state after Android / OEM broadcasts settle. */
    private fun isCurrentlyPlugged(): Boolean {
        val sticky = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        return sticky?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
    }

    private fun getCurrentBatteryPercent(): Int {
        val capacity = getSystemService(BatteryManager::class.java)
            .getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        if (capacity in 0..100) return capacity
        val sticky = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = sticky?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = sticky?.getIntExtra(BatteryManager.EXTRA_SCALE, 100)?.coerceAtLeast(1) ?: 100
        return if (level >= 0) (level * 100 / scale) else -1
    }

    /** Plays the disconnect MP3 once for every genuine unplug, at any battery level. */
    private fun playChargingStoppedAnnouncementOnce(percent: Int) {
        android.util.Log.i(TAG, "Handling charging-stopped audio at unplug battery=$percent%")
        val prefs = getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (!isSoundEnabled(KEY_DISCONNECT_ALERT_ENABLED)) {
            prefs.edit().putBoolean(KEY_DISCONNECT_ANNOUNCED, true)
                .putBoolean(KEY_LAST_CHARGING_STATE, false).apply()
            return
        }
        if (prefs.getBoolean(KEY_DISCONNECT_ANNOUNCED, false)) {
            android.util.Log.i(TAG, "Charging-stopped audio skipped: already announced for this unplug")
            return
        }
        // Commit before starting playback so duplicate Android broadcasts cannot
        // start the same clip twice. A load/start failure re-arms it for retry.
        prefs.edit()
            .putBoolean(KEY_DISCONNECT_ANNOUNCED, true)
            .putBoolean(KEY_LAST_CHARGING_STATE, false)
            .commit()
        stopChargingStoppedPlayback()
        runCatching {
            val player = MediaPlayer.create(applicationContext, R.raw.charging_stopped, AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build(), 0)
                ?: throw IllegalStateException("Could not load bundled charging-stopped audio")
            chargingStoppedPlayer = player
            player.setOnCompletionListener { completed ->
                completed.release()
                if (chargingStoppedPlayer === completed) chargingStoppedPlayer = null
            }
            player.setOnErrorListener { failed, what, extra ->
                android.util.Log.e(TAG, "Charging-stopped audio failed: what=$what extra=$extra")
                ChatWorkChargingReporter.capture(
                    applicationContext, "charging_audio", "error", "MediaPlayerError",
                    "Charging-stopped MP3 failed: what=$what extra=$extra",
                    source = "charging_stopped.mp3"
                )
                failed.release()
                if (chargingStoppedPlayer === failed) chargingStoppedPlayer = null
                true
            }
            val alarmVolume = (getSystemService(Context.AUDIO_SERVICE) as AudioManager)
                .getStreamVolume(AudioManager.STREAM_ALARM)
            if (alarmVolume == 0) {
                ChatWorkChargingReporter.capture(
                    applicationContext, "charging_audio", "warning", "AlarmVolumeMuted",
                    "Alarm stream volume is zero; unplug audio may be inaudible",
                    source = "charging_stopped.mp3"
                )
            }
            player.start()
            android.util.Log.i(TAG, "Charging-stopped MP3 playback started")
        }.onFailure { error ->
            android.util.Log.e(TAG, "Could not play charging-stopped MP3", error)
            ChatWorkChargingReporter.capture(applicationContext, "charging_audio", "error", error, source = "charging_stopped.mp3")
            prefs.edit().putBoolean(KEY_DISCONNECT_ANNOUNCED, false).apply()
        }
    }

    private fun startAlarmLoop() {
        if (!isSoundEnabled(KEY_FULL_ALERT_ENABLED)) return
        if (alertRingtone?.isPlaying == true) return
        stopAlertAlarm()
        runCatching {
            val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
                ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
                ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
            if (uri == null) {
                android.util.Log.w(TAG, "No alarm, ringtone, or notification sound is configured on this device")
                return@runCatching
            }
            alertRingtone = RingtoneManager.getRingtone(this, uri)?.apply {
                // Alarm usage is independent of the normal ringtone/notification stream,
                // so the alert can sound when the phone's ringer mode is Silent.
                // Android Do Not Disturb policies may still suppress alarms.
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ALARM)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                )
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) isLooping = true
                play()
            }
        }.onFailure {
            android.util.Log.e(TAG, "Could not start repeating battery alarm", it)
            ChatWorkChargingReporter.capture(applicationContext, "charging_alarm", "error", it)
        }
    }

    private fun resumeAlarmIfNeeded() {
        val prefs = getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.getBoolean(KEY_ALERTED, false) && !prefs.getBoolean(KEY_ACKNOWLEDGED, false) &&
            isSoundEnabled(KEY_FULL_ALERT_ENABLED)
        ) {
            // Resume only the bundled voice after service recreation/settings
            // changes; never start a second system ringtone alongside it.
            startFullChargeVoice()
        }
    }

    private fun isSoundEnabled(key: String): Boolean {
        val prefs = getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return !prefs.getBoolean(KEY_SILENT_MODE, false) && prefs.getBoolean(key, true)
    }

    /** Apply changed switches immediately without stopping battery monitoring or the full-charge UI. */
    private fun applyAudioPreferences() {
        if (!isSoundEnabled(KEY_START_ALERT_ENABLED)) stopChargingStartPlayback()
        if (!isSoundEnabled(KEY_DISCONNECT_ALERT_ENABLED)) stopChargingStoppedPlayback()
        if (!isSoundEnabled(KEY_FULL_ALERT_ENABLED)) {
            stopAlertAlarm()
            stopFullChargeVoice()
        } else {
            resumeAlarmIfNeeded()
        }
        if (!getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_FULL_ALERT_ENABLED, true)) {
            sendBroadcast(Intent(ChatWorkChargingCompleteActivity.ACTION_CLOSE_ON_UNPLUG).setPackage(packageName))
            getSystemService(NotificationManager::class.java).cancel(ALERT_NOTIFICATION_ID)
            getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_ACKNOWLEDGED, true).apply()
        }
    }

    private fun stopAlertAlarm() {
        runCatching { alertRingtone?.stop() }
        alertRingtone = null
    }

    private fun acknowledgeAlert() {
        stopAlertAlarm()
        stopFullChargeVoice()
        getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_ACKNOWLEDGED, true).apply()
        getSystemService(NotificationManager::class.java).cancel(ALERT_NOTIFICATION_ID)
    }

    private fun buildMonitorNotification(percent: Int = -1, chargingOverride: Boolean? = null): Notification {
        val openIntent = PendingIntent.getActivity(
            this, MONITOR_REQUEST_CODE, Intent(this, OfflineAiChatActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val prefs = getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val hideDetails = prefs.getBoolean(KEY_MONITOR_NOTIFICATION_HIDDEN, false)
        val notificationChannel = if (hideDetails) MONITOR_QUIET_CHANNEL else MONITOR_CHANNEL
        val notificationTitle = if (hideDetails) "ChatWork" else "ChatWork Battery Protection"
        // Resolve a current percentage even when the service first starts
        // before its first ACTION_BATTERY_CHANGED callback is delivered.
        val livePercent = if (percent in 0..100) {
            percent
        } else {
            val capacity = getSystemService(BatteryManager::class.java)
                .getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
            if (capacity in 0..100) capacity else {
                val sticky = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
                val level = sticky?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
                val scale = sticky?.getIntExtra(BatteryManager.EXTRA_SCALE, 100)?.coerceAtLeast(1) ?: 100
                if (level >= 0) (level * 100 / scale) else -1
            }
        }
        val chargingNow = chargingOverride ?: prefs.getBoolean(KEY_LAST_CHARGING_STATE, false)
        val powerState = if (chargingNow) "Charging" else "On battery"
        val notificationText = if (hideDetails) {
            "Battery monitoring is active"
        } else if (livePercent in 0..100) {
            "$powerState · $livePercent% 🔋"
        } else {
            "$powerState · Battery --% 🔋"
        }
        val expandedText = notificationText
        val restoreIntent = Intent(this, ChatWorkChargingPowerReceiver::class.java).apply {
            action = ACTION_RESTORE_MONITOR_NOTIFICATION
        }
        val restorePendingIntent = PendingIntent.getBroadcast(
            this, MONITOR_RESTORE_REQUEST_CODE, restoreIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val publicNotification = NotificationCompat.Builder(this, notificationChannel)
            .setSmallIcon(R.drawable.ic_chatwork_notification)
            .setDeleteIntent(restorePendingIntent)
            .setContentTitle(notificationTitle)
            .setContentText(notificationText)
            .setStyle(NotificationCompat.BigTextStyle().bigText(expandedText))
            .setVisibility(if (hideDetails) NotificationCompat.VISIBILITY_SECRET else NotificationCompat.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .build()
            .apply {
                // Keep Clear all from removing the public/lock-screen copy.
                flags = flags or Notification.FLAG_NO_CLEAR
            }

        return NotificationCompat.Builder(this, MONITOR_CHANNEL)
            .setSmallIcon(R.drawable.ic_chatwork_notification)
            .setDeleteIntent(restorePendingIntent)
            .setContentTitle(notificationTitle)
            .setContentText(notificationText)
            .setStyle(NotificationCompat.BigTextStyle().bigText(expandedText))
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setPublicVersion(publicNotification)
            .setContentIntent(openIntent)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setVisibility(if (hideDetails) NotificationCompat.VISIBILITY_SECRET else NotificationCompat.VISIBILITY_PUBLIC)
            .setPriority(if (hideDetails) NotificationCompat.PRIORITY_MIN else NotificationCompat.PRIORITY_LOW)
            .setOngoing(true)
            .setSilent(true)
            .setShowWhen(false)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
            .apply {
                // Prevent accidental removal through Clear all where Android permits it.
                flags = flags or Notification.FLAG_NO_CLEAR
            }
    }

    private fun createChannels() {
        val manager = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(
                NotificationChannel(MONITOR_CHANNEL, "Charging monitor", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "Shows live charging status on the lock screen and notification shade"
                    lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                    setShowBadge(false)
                    setSound(null, null)
                }
            )
            manager.createNotificationChannel(
                NotificationChannel(MONITOR_QUIET_CHANNEL, "Charging monitor (minimized)", NotificationManager.IMPORTANCE_MIN).apply {
                    description = "Keeps the required battery-monitoring foreground service notification minimized"
                    lockscreenVisibility = Notification.VISIBILITY_SECRET
                    setShowBadge(false)
                    setSound(null, null)
                }
            )
            manager.createNotificationChannel(
                NotificationChannel(ALERT_CHANNEL, "Battery fully charged", NotificationManager.IMPORTANCE_HIGH).apply {
                    description = "Repeating alarm and persistent notification when the phone reaches 100% while charging"
                    lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                    enableVibration(true)
                    vibrationPattern = longArrayOf(0, 500, 300, 500, 300, 500)
                    setSound(null, null)
                }
            )
        }
    }

    override fun onDestroy() {
        serviceDestroyed = true
        edgeHandler.removeCallbacksAndMessages(null)
        stopChargingStartPlayback()
        stopChargingStoppedPlayback()
        stopFullChargeVoice()
        stopAlertAlarm()
        if (batteryReceiverRegistered) runCatching { unregisterReceiver(batteryReceiver) }
        batteryReceiverRegistered = false
        getSystemService(NotificationManager::class.java).apply {
            cancel(MONITOR_NOTIFICATION_ID)
            cancel(ALERT_NOTIFICATION_ID)
            cancel(PROTECTION_NOTIFICATION_ID)
        }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private val START_AUDIO_ACTIVE = AtomicBoolean(false)
        const val PREFS = "chatwork_charging_alert"
        const val KEY_ALERTED = "alerted_this_charge"
        const val KEY_ACKNOWLEDGED = "alert_acknowledged"
        const val KEY_STARTED_ANNOUNCED = "charging_start_announced"
        const val KEY_START_ANNOUNCEMENT_PENDING = "charging_start_announcement_pending"
        const val KEY_CHARGING_SESSION_ACTIVE = "charging_session_active"
        const val KEY_LAST_CHARGING_STATE = "last_charging_state"
        const val KEY_DISCONNECT_ANNOUNCED = "charging_disconnect_announced"
        const val KEY_TTS_UNAVAILABLE = "charging_offline_tts_unavailable"
        const val KEY_START_ALERT_ENABLED = "charging_start_alert_enabled"
        const val KEY_DISCONNECT_ALERT_ENABLED = "charging_disconnect_alert_enabled"
        const val KEY_FULL_ALERT_ENABLED = "battery_full_alert_enabled"
        const val KEY_SILENT_MODE = "silent_charging_mode"
        const val KEY_MONITOR_ENABLED = "charging_monitor_enabled"
        const val KEY_MONITOR_NOTIFICATION_HIDDEN = "charging_monitor_notification_hidden" // Retained for compatibility with older installs.
        const val ACTION_SETTINGS_CHANGED = "com.worklyindia.chatwork.CHARGING_SETTINGS_CHANGED"
        const val ACTION_START = "com.worklyindia.chatwork.CHARGING_MONITOR_START"
        const val ACTION_STOP = "com.worklyindia.chatwork.CHARGING_MONITOR_STOP"
        const val ACTION_ACKNOWLEDGE = "com.worklyindia.chatwork.CHARGING_ALERT_ACKNOWLEDGE"
        const val ACTION_POWER_CONNECTED = "com.worklyindia.chatwork.CHARGING_POWER_CONNECTED"
        const val ACTION_POWER_DISCONNECTED = "com.worklyindia.chatwork.CHARGING_POWER_DISCONNECTED"
        private const val TAG = "ChatWorkCharging"
        private const val MONITOR_CHANNEL = "workly_charging_monitor"
        private const val MONITOR_QUIET_CHANNEL = "workly_charging_monitor_quiet"
        const val ALERT_CHANNEL = "workly_battery_full_alert"
        const val MONITOR_NOTIFICATION_ID = 8210
        const val ALERT_NOTIFICATION_ID = 8211
        const val PROTECTION_NOTIFICATION_ID = 8209

        fun hasFullScreenAccess(context: Context): Boolean {
            return Build.VERSION.SDK_INT < 34 ||
                context.getSystemService(NotificationManager::class.java).canUseFullScreenIntent()
        }

        fun stopMonitoring(context: Context) {
            context.stopService(Intent(context, ChatWorkChargingMonitorService::class.java))
            context.getSystemService(NotificationManager::class.java).apply {
                cancel(MONITOR_NOTIFICATION_ID)
                cancel(ALERT_NOTIFICATION_ID)
                cancel(PROTECTION_NOTIFICATION_ID)
            }
        }
        private const val MONITOR_REQUEST_CODE = 8212
        private const val MONITOR_RESTORE_REQUEST_CODE = 8215
        const val ACTION_RESTORE_MONITOR_NOTIFICATION = "com.worklyindia.chatwork.CHARGING_MONITOR_RESTORE_NOTIFICATION"
        private const val ALERT_REQUEST_CODE = 8213
        private const val STOP_ALERT_REQUEST_CODE = 8214
    }
}

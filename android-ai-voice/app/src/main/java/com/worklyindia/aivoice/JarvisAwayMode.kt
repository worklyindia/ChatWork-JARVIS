package com.worklyindia.aivoice

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.telephony.TelephonyManager
import androidx.core.app.NotificationCompat

/**
 * Away Mode stores an explicit user-selected state and alerts the user about
 * incoming cellular calls. It does NOT answer calls or send messages to callers.
 */
object JarvisAwayMode {
    private const val PREFS = "jarvis_away_mode"
    private const val KEY_ENABLED = "enabled"

    fun isEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_ENABLED, false)

    fun setEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_ENABLED, enabled).apply()
    }

    fun handleVoiceCommand(context: Context, spoken: String): String? {
        val text = spoken.lowercase(java.util.Locale.ROOT)
        val awayOn = listOf(
            "bahar ja raha", "bahar ja rahi", "bahar gaya", "bahar jaa raha",
            "away mode on", "enable away mode", "main bahar", "out ja raha",
            "out of office", "do not disturb while away"
        ).any(text::contains)
        val awayOff = listOf(
            "ghar aa gaya", "ghar aa gayi", "wapas aa gaya", "wapas aa gayi",
            "main aa gaya", "main aa gayi", "away mode off", "disable away mode",
            "i am back", "back home"
        ).any(text::contains)

        return when {
            awayOn && !awayOff -> {
                setEnabled(context, true)
                if (context.checkSelfPermission(android.Manifest.permission.READ_PHONE_STATE) ==
                    android.content.pm.PackageManager.PERMISSION_GRANTED) {
                    "Away Mode ON. Incoming cellular calls will trigger an alert on this phone. JARVIS cannot automatically answer or speak to the caller yet."
                } else {
                    "Away Mode ON, but incoming-call alerts need Phone permission. Open ChatWork App Info and allow Phone permission. JARVIS will not answer or message callers automatically."
                }
            }
            awayOff -> {
                setEnabled(context, false)
                "Welcome back. Away Mode OFF."
            }
            else -> null
        }
    }
}

class JarvisAwayCallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != TelephonyManager.ACTION_PHONE_STATE_CHANGED ||
            !JarvisAwayMode.isEnabled(context) ||
            intent.getStringExtra(TelephonyManager.EXTRA_STATE) != TelephonyManager.EXTRA_STATE_RINGING
        ) return

        if (context.checkSelfPermission(android.Manifest.permission.READ_PHONE_STATE) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED) return

        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channelId = "jarvis_away_calls"
        if (Build.VERSION.SDK_INT >= 26) {
            manager.createNotificationChannel(
                NotificationChannel(channelId, "JARVIS Away Mode calls", NotificationManager.IMPORTANCE_HIGH)
            )
        }
        val caller = intent.getStringExtra(TelephonyManager.EXTRA_INCOMING_NUMBER)
        val detail = caller?.takeIf { it.isNotBlank() }?.let { "Incoming call from $it" }
            ?: "An incoming cellular call is ringing"
        val notification = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(android.R.drawable.sym_call_incoming)
            .setContentTitle("JARVIS Away Mode")
            .setContentText(detail)
            .setStyle(NotificationCompat.BigTextStyle().bigText("$detail. Away Mode is active. This is an alert for you; no automatic reply was sent."))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .build()
        manager.notify(72041, notification)
    }
}

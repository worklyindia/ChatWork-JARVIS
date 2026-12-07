package com.worklyindia.aivoice.openuiphone.service

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.worklyindia.aivoice.openuiphone.OpenUiPhoneActivity
import com.worklyindia.aivoice.R

object CallNotificationManager {

  private const val INCOMING_CHANNEL_ID = "incoming_calls_channel"
  private const val INCOMING_SILENT_CHANNEL_ID = "incoming_calls_silent"
  private const val ACTIVE_CHANNEL_ID = "active_calls_channel"
  private const val MISSED_CHANNEL_ID = "missed_calls_channel"

  const val INCOMING_NOTIFICATION_ID = 1001
  const val ACTIVE_NOTIFICATION_ID = 1002
  const val MISSED_NOTIFICATION_BASE_ID = 2000

  fun setupNotificationChannels(context: Context) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
      try {
        val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
          ?: return

        val incomingChannel = NotificationChannel(
          INCOMING_CHANNEL_ID,
          "Входящие вызовы",
          NotificationManager.IMPORTANCE_HIGH
        ).apply {
          description = "Уведомления о входящих звонках"
          setSound(null, null)
          enableVibration(true)
          lockscreenVisibility = android.app.Notification.VISIBILITY_PUBLIC
        }

        val silentChannel = NotificationChannel(
          INCOMING_SILENT_CHANNEL_ID,
          "Входящие вызовы (тихо)",
          NotificationManager.IMPORTANCE_LOW
        ).apply {
          description = "Фоновая карточка вызова уже показана на экране"
          setSound(null, null)
          setShowBadge(false)
          lockscreenVisibility = android.app.Notification.VISIBILITY_PUBLIC
        }

        val activeChannel = NotificationChannel(
          ACTIVE_CHANNEL_ID,
          "Текущий вызов",
          NotificationManager.IMPORTANCE_LOW
        ).apply {
          description = "Уведомления о текущем разговоре"
          setSound(null, null)
          lockscreenVisibility = android.app.Notification.VISIBILITY_PUBLIC
        }

        val missedChannel = NotificationChannel(
          MISSED_CHANNEL_ID,
          "Пропущенные вызовы",
          NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
          description = "Уведомления о пропущенных звонках"
          lockscreenVisibility = android.app.Notification.VISIBILITY_PUBLIC
        }

        notificationManager.createNotificationChannel(incomingChannel)
        notificationManager.createNotificationChannel(silentChannel)
        notificationManager.createNotificationChannel(activeChannel)
        notificationManager.createNotificationChannel(missedChannel)
      } catch (_: Exception) {}
    }
  }

  fun showIncomingCallNotification(
    context: Context,
    number: String,
    name: String,
    photoUri: String? = null,
    silent: Boolean = false
  ) {
    try {
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
          return
        }
      }
      setupNotificationChannels(context)

      val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        ?: return

      val displayName = if (name.isNotBlank() && name != number) name else number
      val displaySub = if (name.isNotBlank() && name != number) number else "Входящий вызов"

      val fullScreenIntent = Intent(context, OpenUiPhoneActivity::class.java).apply {
        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        action = "ACTION_INCOMING_CALL"
      }
      val fullScreenPendingIntent = PendingIntent.getActivity(
        context,
        0,
        fullScreenIntent,
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
      )

      val answerIntent = Intent(context, OpenUiPhoneActivity::class.java).apply {
        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
        action = "ACTION_ANSWER_CALL"
      }
      val answerPendingIntent = PendingIntent.getActivity(
        context,
        1,
        answerIntent,
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
      )

      val rejectIntent = Intent(context, CallActionReceiver::class.java).apply {
        action = CallActionReceiver.ACTION_REJECT
      }
      val rejectPendingIntent = PendingIntent.getBroadcast(
        context,
        2,
        rejectIntent,
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
      )

      val keyguardManager = context.getSystemService(Context.KEYGUARD_SERVICE) as? android.app.KeyguardManager
      val isLocked = keyguardManager?.isKeyguardLocked == true

      val initials = run {
        val parts = displayName.trim().split(" ").filter { it.isNotBlank() }
        parts.take(2).mapNotNull { it.firstOrNull()?.uppercaseChar() }
          .joinToString("")
          .ifBlank { "#" }
      }

      val customView = android.widget.RemoteViews(
        context.packageName,
        R.layout.opui_incoming_call_notification
      ).apply {
        setTextViewText(R.id.notif_title, displayName)
        setTextViewText(
          R.id.notif_subtitle,
          if (name.isNotBlank() && name != number) number else "Входящий вызов"
        )
        setTextViewText(R.id.notif_avatar, initials)
        setOnClickPendingIntent(R.id.notif_answer, answerPendingIntent)
        setOnClickPendingIntent(R.id.notif_decline, rejectPendingIntent)
      }

      val builder = NotificationCompat.Builder(
        context,
        if (silent) INCOMING_SILENT_CHANNEL_ID else INCOMING_CHANNEL_ID
      )
        .setSmallIcon(R.drawable.ic_stat_phone)
        .setContentTitle(displayName)
        .setContentText(displaySub)
        .setCategory(NotificationCompat.CATEGORY_CALL)
        .setPriority(if (silent) NotificationCompat.PRIORITY_LOW else NotificationCompat.PRIORITY_MAX)
        .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
        .setOngoing(true)
        .setAutoCancel(false)
        .setColor(0xFF1E1E2C.toInt())
        .setStyle(NotificationCompat.DecoratedCustomViewStyle())
        .setCustomContentView(customView)
        .setCustomBigContentView(customView)
        .setContentIntent(fullScreenPendingIntent)
        .setSilent(silent)
        .setFullScreenIntent(fullScreenPendingIntent, !silent)

      notificationManager.notify(INCOMING_NOTIFICATION_ID, builder.build())
    } catch (_: Exception) {}
  }

  fun buildActiveCallNotification(
    context: Context,
    number: String,
    name: String,
    durationSec: Long = 0L,
    statusLabel: String? = null
  ): android.app.Notification {
    setupNotificationChannels(context)

    val displayName = if (name.isNotBlank() && name != number) name else number
    val mins = durationSec / 60
    val secs = durationSec % 60
    val durationText = String.format("%02d:%02d", mins, secs)
    val textToDisplay = statusLabel ?: "Разговор ($durationText)"

    val contentIntent = Intent(context, OpenUiPhoneActivity::class.java).apply {
      flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
    }
    val pendingContentIntent = PendingIntent.getActivity(
      context,
      3,
      contentIntent,
      PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )

    val endCallIntent = Intent(context, CallActionReceiver::class.java).apply {
      action = CallActionReceiver.ACTION_END
    }
    val endCallPendingIntent = PendingIntent.getBroadcast(
      context,
      4,
      endCallIntent,
      PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )

    return NotificationCompat.Builder(context, ACTIVE_CHANNEL_ID)
      .setSmallIcon(R.drawable.ic_stat_phone)
      .setContentTitle(displayName)
      .setContentText(textToDisplay)
      .setCategory(NotificationCompat.CATEGORY_CALL)
      .setPriority(NotificationCompat.PRIORITY_LOW)
      .setOngoing(true)
      .setContentIntent(pendingContentIntent)
      .addAction(R.drawable.ic_stat_phone, "Завершить", endCallPendingIntent)
      .build()
  }

  fun showActiveCallNotification(
    context: Context,
    number: String,
    name: String,
    durationSec: Long = 0L,
    statusLabel: String? = null
  ) {
    try {
      cancelIncomingNotification(context)

      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
          return
        }
      }

      val notification = buildActiveCallNotification(context, number, name, durationSec, statusLabel)
      val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
      notificationManager?.notify(ACTIVE_NOTIFICATION_ID, notification)

      if (context is CallService) {
        context.startCallForeground(notification)
      }
    } catch (_: Exception) {}
  }

  fun showMissedCallNotification(context: Context, number: String, name: String) {
    try {
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
          return
        }
      }
      setupNotificationChannels(context)

      val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        ?: return

      cancelIncomingNotification(context)

      val displayName = if (name.isNotBlank() && name != number) name else number
      val subText = if (name.isNotBlank() && name != number) number else "Пропущенный вызов"

      val callbackIntent = Intent(context, CallActionReceiver::class.java).apply {
        action = CallActionReceiver.ACTION_CALLBACK
        putExtra("EXTRA_NUMBER", number)
        putExtra("EXTRA_NAME", name)
      }
      val callbackPendingIntent = PendingIntent.getBroadcast(
        context,
        (MISSED_NOTIFICATION_BASE_ID + System.currentTimeMillis() % 1000).toInt(),
        callbackIntent,
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
      )

      val cleanNumber = number.trim().filterIndexed { index, c -> c.isDigit() || (index == 0 && c == '+') }
      val smsIntent = Intent(Intent.ACTION_SENDTO, android.net.Uri.parse("smsto:${android.net.Uri.encode(cleanNumber)}")).apply {
        putExtra("address", cleanNumber)
        flags = Intent.FLAG_ACTIVITY_NEW_TASK
      }
      val smsPendingIntent = PendingIntent.getActivity(
        context,
        (MISSED_NOTIFICATION_BASE_ID + 1).toInt(),
        smsIntent,
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
      )

      val builder = NotificationCompat.Builder(context, MISSED_CHANNEL_ID)
        .setSmallIcon(R.drawable.ic_stat_phone)
        .setContentTitle("Пропущенный вызов")
        .setContentText("$displayName • $subText")
        .setCategory(NotificationCompat.CATEGORY_CALL)
        .setPriority(NotificationCompat.PRIORITY_DEFAULT)
        .setAutoCancel(true)
        .addAction(R.drawable.ic_stat_phone, "Перезвонить", callbackPendingIntent)
        .addAction(R.drawable.ic_stat_phone, "Сообщение", smsPendingIntent)

      val notifId = MISSED_NOTIFICATION_BASE_ID + (System.currentTimeMillis() % 100).toInt()
      notificationManager.notify(notifId, builder.build())
    } catch (_: Exception) {}
  }

  fun cancelIncomingNotification(context: Context) {
    try {
      val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
      notificationManager?.cancel(INCOMING_NOTIFICATION_ID)
    } catch (_: Exception) {}
  }

  fun cancelActiveNotification(context: Context) {
    try {
      val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
      notificationManager?.cancel(ACTIVE_NOTIFICATION_ID)
    } catch (_: Exception) {}
  }

  fun cancelAllCallNotifications(context: Context) {
    cancelIncomingNotification(context)
    cancelActiveNotification(context)
  }
}
